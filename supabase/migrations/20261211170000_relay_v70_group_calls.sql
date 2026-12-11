-- Relay v70: group voice calls.
--
-- A call in a group chat: the one who starts it is in, everyone else in the group rings. Each phone connects to
-- every other phone in the call (a mesh), so at most 8 people can be in at once; the rest of the group can join
-- when someone leaves. Setup messages (offers, answers, network candidates) go through group_call_signals, one row
-- per recipient. The sound itself goes phone to phone, encrypted by WebRTC.
--
-- Not applied to the live database until NIS says yes.

begin;

create table if not exists private.group_calls (
  id uuid primary key,
  conversation_id uuid not null references private.conversations(id) on delete cascade,
  started_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  ended_at timestamptz
);
-- One live call per group.
create unique index if not exists group_calls_one_live on private.group_calls (conversation_id) where ended_at is null;

create table if not exists private.group_call_people (
  call_id uuid not null references private.group_calls(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  state text not null check (state in ('ringing', 'joined', 'left', 'declined', 'missed')),
  device text check (device is null or char_length(device) <= 64),
  rang_at timestamptz not null default now(),
  joined_at timestamptz,
  left_at timestamptz,
  seen_at timestamptz not null default now(),
  primary key (call_id, user_id)
);
create index if not exists group_call_people_user on private.group_call_people (user_id, state);

create table if not exists private.group_call_signals (
  id bigint generated always as identity primary key,
  call_id uuid not null references private.group_calls(id) on delete cascade,
  sender_id uuid not null,
  recipient_id uuid not null,
  kind text not null,
  payload text not null,
  created_at timestamptz not null default now()
);
create index if not exists group_call_signals_inbox on private.group_call_signals (call_id, recipient_id, id);

alter table private.group_calls enable row level security;
alter table private.group_call_people enable row level security;
alter table private.group_call_signals enable row level security;
revoke all on private.group_calls, private.group_call_people, private.group_call_signals from public, anon, authenticated;

-- Limits -----------------------------------------------------------------------------------------------------------

create or replace function private.group_call_max() returns integer language sql immutable as $$ select 8 $$;
-- A phone that hasn't said it's still there for this long has left (the app says so every 10 seconds).
create or replace function private.group_call_stale() returns interval language sql immutable as $$ select interval '30 seconds' $$;
-- How long the others ring.
create or replace function private.group_call_ring() returns interval language sql immutable as $$ select interval '45 seconds' $$;

-- Helpers ----------------------------------------------------------------------------------------------------------

/** The group's name, for notifications. */
create or replace function private.group_call_title(conversation uuid)
returns text language sql stable security definer set search_path = '' as $$
  select coalesce(nullif(c.title, ''), 'Group call') from private.conversations c where c.id = conversation
$$;

/** Whether uid is talking in a one-to-one call right now. */
create or replace function private.in_direct_call(uid uuid)
returns boolean language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.calls c
    where (c.caller_id = uid or c.callee_id = uid) and c.state = 'accepted' and c.ended_at is null)
$$;

/** Raises not_allowed unless uid is still in the group chat. */
create or replace function private.require_group_member(conversation uuid, uid uuid)
returns void language plpgsql stable security definer set search_path = '' as $$
begin
  if not exists (
    select 1 from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = conversation and c.type = 'group' and m.user_id = uid and not m.removed
  ) then
    raise exception 'not_allowed';
  end if;
end $$;

/** Tells every phone in the group (as its app listens) that something about a call changed. */
create or replace function private.group_call_hint(call uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare person uuid;
begin
  for person in select p.user_id from private.group_call_people p where p.call_id = call loop
    perform realtime.send(jsonb_build_object('group_call_id', call), 'call', 'user:' || person, true);
  end loop;
end $$;

/** Stops the ringing push for one person, and for people who were never answered, says they missed it. */
create or replace function private.group_call_stop_ring(call uuid, person uuid, missed boolean)
returns void language plpgsql security definer set search_path = '' as $$
declare g private.group_calls;
begin
  update private.push_outbox o set done_at = now()
    where o.done_at is null and o.dedupe_key = 'gcall:' || call || ':' || person;
  if not missed then return; end if;
  select * into g from private.group_calls where id = call;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'call_over', person, jsonb_build_object(
        'callId', g.id, 'conversationId', g.conversation_id, 'group', 'true', 'video', 'false', 'outcome', 'missed',
        'callerId', g.started_by, 'callerAvatar', '',
        'callerName', private.group_call_title(g.conversation_id)),
      'gcall_over:' || call || ':' || person
    from public.user_settings s
    where s.user_id = person and s.notify_calls
      and exists (select 1 from private.devices d where d.user_id = person)
    on conflict (dedupe_key) do nothing;
end $$;

/**
 * Brings a call up to date: phones that went quiet have left, people who weren't answered missed it, and a call
 * with nobody left in it is over.
 */
create or replace function private.group_call_tidy(call uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare person uuid;
begin
  if not exists (select 1 from private.group_calls g where g.id = call and g.ended_at is null) then return; end if;
  update private.group_call_people p set state = 'left', left_at = now()
    where p.call_id = call and p.state = 'joined' and p.seen_at < now() - private.group_call_stale();
  for person in
    update private.group_call_people p set state = 'missed'
      where p.call_id = call and p.state = 'ringing' and p.rang_at < now() - private.group_call_ring()
      returning p.user_id
  loop
    perform private.group_call_stop_ring(call, person, true);
  end loop;
  if not exists (select 1 from private.group_call_people p where p.call_id = call and p.state = 'joined') then
    update private.group_calls g set ended_at = now() where g.id = call;
    for person in
      update private.group_call_people p set state = 'missed'
        where p.call_id = call and p.state = 'ringing' returning p.user_id
    loop
      perform private.group_call_stop_ring(call, person, true);
    end loop;
    delete from private.group_call_signals s where s.call_id = call;
    perform private.group_call_hint(call);
  end if;
end $$;

/** What the app shows: the call, its people and where I stand. */
create or replace function private.group_call_card(call uuid, uid uuid)
returns jsonb language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'id', g.id,
    'conversation_id', g.conversation_id,
    'title', private.group_call_title(g.conversation_id),
    'started_by', g.started_by,
    'created_at', g.created_at,
    'ended_at', g.ended_at,
    'me', (select p.state from private.group_call_people p where p.call_id = g.id and p.user_id = uid),
    'people', coalesce((
      select jsonb_agg(jsonb_build_object(
          'user_id', p.user_id,
          'username', coalesce(pr.username, ''),
          'display_name', coalesce(nullif(m.nickname, ''), nullif(pr.display_name, ''), pr.username, ''),
          'avatar_path', pr.avatar_path,
          'state', p.state,
          'joined_at', p.joined_at)
        order by p.joined_at nulls last, p.rang_at)
      from private.group_call_people p
      left join public.profiles pr on pr.id = p.user_id
      left join private.conversation_members m on m.conversation_id = g.conversation_id and m.user_id = p.user_id
      where p.call_id = g.id), '[]'::jsonb)
  )
  from private.group_calls g where g.id = call
$$;

-- What the app calls -----------------------------------------------------------------------------------------------

/** Joins a call I'm part of. Raises call_over or call_full. */
create or replace function private.join_group_call(call uuid, device text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  select * into g from private.group_calls where id = call;
  if g.id is null then raise exception 'not_found'; end if;
  perform private.require_group_member(g.conversation_id, uid);
  perform private.group_call_tidy(call);
  select * into g from private.group_calls where id = call for update;
  if g.ended_at is not null then raise exception 'call_over'; end if;
  if (select count(*) from private.group_call_people p
      where p.call_id = call and p.state = 'joined' and p.user_id <> uid) >= private.group_call_max() then
    raise exception 'call_full';
  end if;
  if private.in_direct_call(uid) then raise exception 'busy'; end if;
  insert into private.group_call_people (call_id, user_id, state, device, joined_at, seen_at)
    values (call, uid, 'joined', left(device, 64), now(), now())
    on conflict (call_id, user_id) do update
      set state = 'joined', device = excluded.device, joined_at = now(), left_at = null, seen_at = now();
  -- A new start for this phone: nothing old waits for it.
  delete from private.group_call_signals s where s.call_id = call and s.recipient_id = uid;
  perform private.group_call_stop_ring(call, uid, false);
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

/**
 * Starts a call in a group chat, or joins the one already going there. Everyone else in the group rings.
 */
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
    select call, m.user_id, 'ringing' from private.conversation_members m
    where m.conversation_id = conversation and not m.removed and m.user_id <> uid
    on conflict do nothing;

  title := private.group_call_title(conversation);
  select coalesce(nullif(p.display_name, ''), p.username, '') as name, coalesce(p.avatar_path, '') as avatar
    into starter from public.profiles p where p.id = uid;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'call', p.user_id, jsonb_build_object(
        'callId', call, 'conversationId', conversation, 'group', 'true', 'video', 'false', 'missed', 'false',
        'callerId', uid, 'callerAvatar', coalesce(starter.avatar, ''),
        -- Older apps show this name; it says who is calling and where.
        'callerName', coalesce(nullif(starter.name, ''), 'Someone') || ' in ' || title,
        'groupTitle', title,
        'expiresAt', (extract(epoch from now() + private.group_call_ring()) * 1000)::bigint::text),
      'gcall:' || call || ':' || p.user_id
    from private.group_call_people p
    join public.user_settings s on s.user_id = p.user_id
    where p.call_id = call and p.state = 'ringing' and s.notify_calls
      and exists (select 1 from private.devices d where d.user_id = p.user_id)
      -- A muted group still rings: a call is the reason to reach someone now. Blocks between two people don't stop
      -- a group call either, same as group messages.
    on conflict (dedupe_key) do nothing;
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

create or replace function private.leave_group_call(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare uid uuid := private.require_user();
begin
  update private.group_call_people p set state = 'left', left_at = now()
    where p.call_id = call and p.user_id = uid and p.state = 'joined';
  delete from private.group_call_signals s where s.call_id = call and (s.recipient_id = uid or s.sender_id = uid);
  perform private.group_call_tidy(call);
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

create or replace function private.decline_group_call(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare uid uuid := private.require_user();
begin
  update private.group_call_people p set state = 'declined'
    where p.call_id = call and p.user_id = uid and p.state = 'ringing';
  perform private.group_call_stop_ring(call, uid, false);
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

/** Every 10 seconds from each phone in the call. */
create or replace function private.group_call_alive(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare uid uuid := private.require_user();
begin
  update private.group_call_people p set seen_at = now()
    where p.call_id = call and p.user_id = uid and p.state = 'joined';
  perform private.group_call_tidy(call);
  return private.group_call_card(call, uid);
end $$;

create or replace function private.get_group_call(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  select * into g from private.group_calls where id = call;
  if g.id is null then return null; end if;
  perform private.require_group_member(g.conversation_id, uid);
  perform private.group_call_tidy(call);
  return private.group_call_card(call, uid);
end $$;

/** Calls going on now in my groups: the ones ringing me, and the ones I could join. */
create or replace function private.my_group_calls()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  call uuid;
begin
  for call in
    select g.id from private.group_calls g
    join private.conversation_members m on m.conversation_id = g.conversation_id and m.user_id = uid and not m.removed
    where g.ended_at is null
  loop
    perform private.group_call_tidy(call);
  end loop;
  return coalesce((
    select jsonb_agg(private.group_call_card(g.id, uid) order by g.created_at desc)
    from private.group_calls g
    join private.conversation_members m on m.conversation_id = g.conversation_id and m.user_id = uid and not m.removed
    where g.ended_at is null
  ), '[]'::jsonb);
end $$;

/** Setup for one other phone in the call. Both must be in it. */
create or replace function private.send_group_signal(call uuid, recipient uuid, signal text, body text)
returns void language plpgsql security definer set search_path = '' as $$
declare uid uuid := private.require_user();
begin
  if signal is null or signal not in ('offer', 'answer', 'candidate', 'restart')
    or body is null or char_length(body) > 60000 or recipient is null or recipient = uid then
    raise exception 'invalid_call';
  end if;
  if not exists (select 1 from private.group_calls g where g.id = call and g.ended_at is null) then
    raise exception 'call_over';
  end if;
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
declare uid uuid := private.require_user();
begin
  return query
    select s.id, s.sender_id, s.kind, s.payload from private.group_call_signals s
    where s.call_id = call and s.recipient_id = uid and s.id > coalesce(after_id, 0)
    order by s.id limit 500;
end $$;

-- Public wrappers ----------------------------------------------------------------------------------------------------

create or replace function public.start_group_call(call_id uuid, conversation_id uuid, device text)
returns jsonb language sql security invoker set search_path = '' as $$ select private.start_group_call(call_id, conversation_id, device) $$;
create or replace function public.join_group_call(call_id uuid, device text)
returns jsonb language sql security invoker set search_path = '' as $$ select private.join_group_call(call_id, device) $$;
create or replace function public.leave_group_call(call_id uuid)
returns jsonb language sql security invoker set search_path = '' as $$ select private.leave_group_call(call_id) $$;
create or replace function public.decline_group_call(call_id uuid)
returns jsonb language sql security invoker set search_path = '' as $$ select private.decline_group_call(call_id) $$;
create or replace function public.group_call_alive(call_id uuid)
returns jsonb language sql security invoker set search_path = '' as $$ select private.group_call_alive(call_id) $$;
create or replace function public.get_group_call(call_id uuid)
returns jsonb language sql security invoker set search_path = '' as $$ select private.get_group_call(call_id) $$;
create or replace function public.my_group_calls()
returns jsonb language sql security invoker set search_path = '' as $$ select private.my_group_calls() $$;
create or replace function public.send_group_signal(call_id uuid, recipient uuid, kind text, payload text)
returns void language sql security invoker set search_path = '' as $$ select private.send_group_signal(call_id, recipient, kind, payload) $$;
create or replace function public.get_group_signals(call_id uuid, after_id bigint)
returns table (id bigint, sender_id uuid, kind text, payload text)
language sql security invoker set search_path = '' as $$ select * from private.get_group_signals(call_id, after_id) $$;

do $$
declare f text;
begin
  foreach f in array array[
    'public.start_group_call(uuid, uuid, text)', 'public.join_group_call(uuid, text)', 'public.leave_group_call(uuid)',
    'public.decline_group_call(uuid)', 'public.group_call_alive(uuid)', 'public.get_group_call(uuid)',
    'public.my_group_calls()', 'public.send_group_signal(uuid, uuid, text, text)', 'public.get_group_signals(uuid, bigint)',
    'private.start_group_call(uuid, uuid, text)', 'private.join_group_call(uuid, text)', 'private.leave_group_call(uuid)',
    'private.decline_group_call(uuid)', 'private.group_call_alive(uuid)', 'private.get_group_call(uuid)',
    'private.my_group_calls()', 'private.send_group_signal(uuid, uuid, text, text)', 'private.get_group_signals(uuid, bigint)'
  ] loop
    execute format('revoke all on function %s from public, anon', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
  foreach f in array array[
    'private.group_call_title(uuid)', 'private.require_group_member(uuid, uuid)', 'private.in_direct_call(uuid)', 'private.group_call_hint(uuid)',
    'private.group_call_stop_ring(uuid, uuid, boolean)', 'private.group_call_tidy(uuid)', 'private.group_call_card(uuid, uuid)'
  ] loop
    execute format('revoke all on function %s from public, anon, authenticated', f);
  end loop;
end $$;

commit;
