-- Relay v80: fix group calls authorization bypass, Close Friends story hijack, and mid-call kick eviction.
--
-- Fixes Critical #2:
-- 1. require_group_member, start_group_call, and my_group_calls previously checked only `not m.removed`, omitting
--    `m.left_seq is null`, `not m.declined`, and `c.close_story_of is null`. Kicked/departed members could start,
--    join, and be rung for group calls, and Close Friends story viewers could start a call on a Close Friends story
--    ID to dump the owner's entire Close Friends list.
-- 2. send_group_signal and get_group_signals did not re-verify active group membership.
-- 3. remove_group_member and leave_group did not evict removed/departed members from an active group call.

create or replace function private.require_group_member(conversation uuid, uid uuid)
returns void language plpgsql stable security definer set search_path = '' as $$
begin
  if not exists (
    select 1
    from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = conversation
      and c.type = 'group'
      and c.close_story_of is null
      and m.user_id = uid
      and m.left_seq is null
      and not m.declined
      and not m.removed
  ) then
    raise exception 'not_allowed';
  end if;
end $$;

create or replace function private.start_group_call(call uuid, conversation uuid, device text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  live uuid;
  title text;
  starter record;
begin
  perform private.require_group_member(conversation, uid);
  perform pg_advisory_xact_lock(hashtextextended('group_call:' || conversation, 0));
  select g.id into live from private.group_calls g where g.conversation_id = conversation and g.ended_at is null;
  if live is not null then
    perform private.group_call_tidy(live);
    if exists (select 1 from private.group_calls g where g.id = live and g.ended_at is null) then
      return private.join_group_call(live, device);
    end if;
  end if;
  if private.in_direct_call(uid) then raise exception 'busy'; end if;
  perform private.check_rate(uid, 'group_call', 20, interval '1 hour');
  if exists (select 1 from private.group_calls g where g.id = call) then raise exception 'invalid_call'; end if;
  insert into private.group_calls (id, conversation_id, started_by) values (call, conversation, uid);
  insert into private.group_call_people (call_id, user_id, state, device, joined_at)
    values (call, uid, 'joined', left(device, 64), now());
  insert into private.group_call_people (call_id, user_id, state)
    select call, m.user_id, 'ringing'
    from private.conversation_members m
    where m.conversation_id = conversation
      and m.left_seq is null
      and not m.declined
      and not m.removed
      and m.user_id <> uid
    on conflict do nothing;

  title := private.group_call_title(conversation);
  select coalesce(nullif(p.display_name, ''), p.username, '') as name, coalesce(p.avatar_path, '') as avatar
    into starter from public.profiles p where p.id = uid;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'call', p.user_id, jsonb_build_object(
        'callId', call, 'conversationId', conversation, 'group', 'true', 'video', 'false', 'missed', 'false',
        'callerId', uid, 'callerAvatar', coalesce(starter.avatar, ''),
        'callerName', coalesce(nullif(starter.name, ''), 'Someone') || ' in ' || title,
        'groupTitle', title,
        'expiresAt', (extract(epoch from now() + private.group_call_ring()) * 1000)::bigint::text),
      'gcall:' || call || ':' || p.user_id
    from private.group_call_people p
    join public.user_settings s on s.user_id = p.user_id
    where p.call_id = call and p.state = 'ringing' and s.notify_calls
      and exists (select 1 from private.devices d where d.user_id = p.user_id)
    on conflict (dedupe_key) do nothing;
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

create or replace function private.my_group_calls()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  call uuid;
begin
  for call in
    select g.id
    from private.group_calls g
    join private.conversations c on c.id = g.conversation_id
    join private.conversation_members m on m.conversation_id = g.conversation_id and m.user_id = uid
    where g.ended_at is null
      and c.type = 'group'
      and c.close_story_of is null
      and m.left_seq is null
      and not m.declined
      and not m.removed
  loop
    perform private.group_call_tidy(call);
  end loop;
  return coalesce((
    select jsonb_agg(private.group_call_card(g.id, uid) order by g.created_at desc)
    from private.group_calls g
    join private.conversations c on c.id = g.conversation_id
    join private.conversation_members m on m.conversation_id = g.conversation_id and m.user_id = uid
    where g.ended_at is null
      and c.type = 'group'
      and c.close_story_of is null
      and m.left_seq is null
      and not m.declined
      and not m.removed
  ), '[]'::jsonb);
end $$;

create or replace function private.send_group_signal(call uuid, recipient uuid, signal text, body text)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  if signal is null or signal not in ('offer', 'answer', 'candidate', 'restart')
    or body is null or char_length(body) > 60000 or recipient is null or recipient = uid then
    raise exception 'invalid_call';
  end if;
  select * into g from private.group_calls x where x.id = call and x.ended_at is null;
  if g.id is null then
    raise exception 'call_over';
  end if;
  perform private.require_group_member(g.conversation_id, uid);
  perform private.require_group_member(g.conversation_id, recipient);
  if (select count(*) from private.group_call_people p
      where p.call_id = call and p.state = 'joined' and p.user_id in (uid, recipient)) < 2 then
    raise exception 'not_allowed';
  end if;
  if (select count(*) from private.group_call_signals s where s.call_id = call and s.sender_id = uid) >= 4000 then
    raise exception 'rate_limited';
  end if;
  insert into private.group_call_signals (call_id, sender_id, recipient_id, kind, payload)
    values (call, uid, recipient, signal, body);
  perform realtime.send(jsonb_build_object('group_call_id', call), 'signal', 'user:' || recipient, true);
end $$;

create or replace function private.get_group_signals(call uuid, after_id bigint)
returns table (id bigint, sender_id uuid, kind text, payload text)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  select * into g from private.group_calls x where x.id = call;
  if g.id is null then return; end if;
  perform private.require_group_member(g.conversation_id, uid);
  return query
    select s.id, s.sender_id, s.kind, s.payload
    from private.group_call_signals s
    where s.call_id = call and s.recipient_id = uid and s.id > coalesce(after_id, 0)
    order by s.id limit 500;
end $$;

-- Only hint active group members who are in the call (not kicked/left ex-members).
create or replace function private.group_call_hint(call uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare person uuid;
begin
  for person in
    select p.user_id
    from private.group_call_people p
    join private.group_calls g on g.id = p.call_id
    join private.conversation_members m
      on m.conversation_id = g.conversation_id and m.user_id = p.user_id
    where p.call_id = call
      and m.left_seq is null
      and not m.declined
      and not m.removed
  loop
    perform realtime.send(jsonb_build_object('group_call_id', call), 'call', 'user:' || person, true);
  end loop;
end $$;

-- Evict a member from any live call in a group when they are removed or leave.
create or replace function private.group_call_evict(conversation uuid, person uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  live uuid;
  prev_state text;
begin
  select g.id into live
  from private.group_calls g
  where g.conversation_id = conversation and g.ended_at is null
  for update;
  if live is null then return; end if;

  select p.state into prev_state
  from private.group_call_people p
  where p.call_id = live and p.user_id = person;

  if prev_state = 'joined' then
    update private.group_call_people p
      set state = 'left', left_at = now()
      where p.call_id = live and p.user_id = person;
  elsif prev_state = 'ringing' then
    update private.group_call_people p
      set state = 'declined'
      where p.call_id = live and p.user_id = person;
    perform private.group_call_stop_ring(live, person, false);
  end if;

  delete from private.group_call_signals s
    where s.call_id = live and (s.sender_id = person or s.recipient_id = person);

  if prev_state in ('joined', 'ringing') then
    perform private.group_call_tidy(live);
    perform private.group_call_hint(live);
    -- Notify the evicted user once so their client tears down the local call session promptly.
    perform realtime.send(jsonb_build_object('group_call_id', live), 'call', 'user:' || person, true);
  end if;
end $$;

revoke all on function private.group_call_evict(uuid, uuid) from public, anon, authenticated;

create or replace function private.remove_group_member(conversation uuid, member uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  perform private.require_admin(conversation, uid);
  if member = uid then raise exception 'invalid_members'; end if;
  if not private.is_active_member(conversation, member) then raise exception 'not_found'; end if;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'removed', 'user', member, 'name', private.name_of(member)));
  update private.conversation_members m set left_seq = change, admin = false
    where m.conversation_id = conversation and m.user_id = member;
  perform private.group_call_evict(conversation, member);
  perform private.hint(conversation, 'message', change);
end $$;

create or replace function private.leave_group(conversation uuid)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not exists (
    select 1 from private.conversations c
    where c.id = conversation and c.type = 'group' and c.close_story_of is null
  ) then raise exception 'not_found'; end if;
  if not private.is_active_member(conversation, uid) then return; end if;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'left'));
  update private.conversation_members m set left_seq = change, admin = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not exists (select 1 from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null and m.admin) then
    update private.conversation_members m set admin = true
      where (m.conversation_id, m.user_id) = (select x.conversation_id, x.user_id from private.conversation_members x
        where x.conversation_id = conversation and x.left_seq is null order by x.joined_at, x.user_id limit 1);
  end if;
  perform private.group_call_evict(conversation, uid);
  perform private.hint(conversation, 'message', change);
end $function$;

-- One-time cleanup: end any live group call attached to a non-group or Close Friends story,
-- and evict any non-active members still marked joined/ringing in live calls.
update private.group_calls g
set ended_at = now()
from private.conversations c
where c.id = g.conversation_id
  and g.ended_at is null
  and (c.type <> 'group' or c.close_story_of is not null);

update private.group_call_people p
set state = case when p.state = 'joined' then 'left' else 'declined' end,
    left_at = case when p.state = 'joined' then now() else p.left_at end
from private.group_calls g
where g.id = p.call_id
  and g.ended_at is null
  and p.state in ('joined', 'ringing')
  and not exists (
    select 1
    from private.conversation_members m
    where m.conversation_id = g.conversation_id
      and m.user_id = p.user_id
      and m.left_seq is null
      and not m.declined
      and not m.removed
  );
