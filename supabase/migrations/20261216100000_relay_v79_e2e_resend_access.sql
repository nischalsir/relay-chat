-- Relay v79: enforce E2E membership, join-time, leave-seq, and story-privacy rules on E2E resend & envelope reads.
--
-- Fixes Critical #1:
-- 1. Kicked/departed group members, removed Close Friends, and newly joined members could call e2e_ask_again and have
--    online members automatically re-encrypt forbidden messages via v75's e2e_asked / e2e_send_again.
-- 2. In encrypted Stories and Close Friends Stories, e2e_asked exposed requester user_id/device_id to other viewers.
-- 3. e2e_envelopes / e2e_pending returned envelopes without checking current entitlement (declined / post-leave / revoked story).
-- 4. Re-adding a removed group member or Close Friend did not advance joined_at, allowing resend requests for the gap.

-- Entitlement to request/receive a resend of message m (active member present when m was sent).
create or replace function private.e2e_may_request(uid uuid, m private.messages) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1
    from private.conversations conv
    join private.conversation_members cm
      on cm.conversation_id = conv.id and cm.user_id = uid
    where conv.id = m.conversation_id
      and cm.left_seq is null
      and not cm.declined
      and (m.sender_id = uid or cm.joined_at <= m.sent_at)
      and (
        conv.type <> 'story'
        or conv.story_of = uid
        or (not private.is_blocked_between(uid, conv.story_of) and private.are_friends(uid, conv.story_of))
      )
      and (
        conv.close_story_of is null
        or conv.close_story_of = uid
        or (
          not private.is_blocked_between(uid, conv.close_story_of)
          and private.are_friends(uid, conv.close_story_of)
          and exists (
            select 1 from private.close_friends cf
            where cf.user_id = conv.close_story_of and cf.friend_id = uid
          )
        )
      )
  )
$$;

-- Entitlement to open an already-delivered envelope for message m.
-- Departed group members may still open pre-leave envelopes (m.seq <= cm.left_seq), never post-leave, declined, or revoked stories.
create or replace function private.e2e_may_open(uid uuid, m private.messages) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1
    from private.conversations conv
    join private.conversation_members cm
      on cm.conversation_id = conv.id and cm.user_id = uid
    where conv.id = m.conversation_id
      and not cm.declined
      and m.seq <= coalesce(cm.left_seq, m.seq)
      and (m.sender_id = uid or cm.joined_at <= m.sent_at)
      and (
        conv.type <> 'story'
        or conv.story_of = uid
        or (
          cm.left_seq is null
          and not private.is_blocked_between(uid, conv.story_of)
          and private.are_friends(uid, conv.story_of)
        )
      )
      and (
        conv.close_story_of is null
        or conv.close_story_of = uid
        or (
          cm.left_seq is null
          and not private.is_blocked_between(uid, conv.close_story_of)
          and private.are_friends(uid, conv.close_story_of)
          and exists (
            select 1 from private.close_friends cf
            where cf.user_id = conv.close_story_of and cf.friend_id = uid
          )
        )
      )
  )
$$;

-- Who may answer a resend request for message m:
-- - Must have had this device registered by m.sent_at and still be an active, non-declined member.
-- - For Stories and Close Friends Stories, ONLY the story author (m.sender_id) may see or answer resends so viewers
--   never learn who else has access to the story or Close Friends list.
create or replace function private.e2e_had_message(uid uuid, device int, m private.messages) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
      select 1 from private.e2e_devices d
      where d.user_id = uid and d.device_id = device and d.created_at <= m.sent_at
    )
    and exists (
      select 1
      from private.conversations conv
      join private.conversation_members cm
        on cm.conversation_id = conv.id and cm.user_id = uid
      where conv.id = m.conversation_id
        and cm.left_seq is null
        and not cm.declined
        and (
          m.sender_id = uid
          or (
            conv.type <> 'story'
            and conv.close_story_of is null
            and conv.type <> 'channel'
            and cm.joined_at <= m.sent_at
          )
        )
    )
$$;

create or replace function private.e2e_ask_again(device int, message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  perform private.require_device(uid, device);
  perform private.check_rate(uid, 'e2e_ask_again', 300, interval '1 hour');
  if not private.e2e_may_request(uid, m) then raise exception 'not_found'; end if;
  if m.type <> 'encrypted' or m.deleted_at is not null or m.sender_device is null then return; end if;
  insert into private.e2e_resend (message_id, user_id, device_id) values (message, uid, device) on conflict do nothing;
  perform private.hint(m.conversation_id, 'message', m.change_seq);
end $$;

create or replace function private.e2e_asked(device int) returns table (message_id uuid, user_id uuid, device_id int)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  since timestamptz;
begin
  perform private.require_device(uid, device);
  select d.created_at into since from private.e2e_devices d where d.user_id = uid and d.device_id = device;
  return query
    select r.message_id, r.user_id, r.device_id
    from private.e2e_resend r
    join private.messages m on m.id = r.message_id
    where m.deleted_at is null
      and m.type = 'encrypted'
      and m.sent_at >= since
      and not (r.user_id = uid and r.device_id = device)
      and private.e2e_had_message(uid, device, m)
      -- Someone else's message is only re-sent to this account's own phones, so nobody can forge it for others.
      and (m.sender_id = uid or r.user_id = uid)
      and private.e2e_may_request(r.user_id, m)
      and (r.user_id = uid or not private.is_blocked_between(uid, r.user_id))
    order by (m.sender_id = uid) desc, r.asked_at
    limit 200;
end $$;

create or replace function private.e2e_send_again(device int, message uuid, to_user uuid, to_device int, kind smallint, body text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages;
  change bigint;
begin
  perform private.require_device(uid, device);
  select x.* into m from private.messages x where x.id = message;
  if not found
     or m.deleted_at is not null
     or m.type <> 'encrypted'
     or not private.e2e_had_message(uid, device, m)
     or (m.sender_id <> uid and to_user <> uid)
     or not private.e2e_may_request(to_user, m)
     or (to_user <> uid and private.is_blocked_between(uid, to_user)) then
    raise exception 'not_allowed';
  end if;
  if not exists (
    select 1 from private.e2e_resend r
    where r.message_id = message and r.user_id = to_user and r.device_id = to_device
  ) then
    raise exception 'not_allowed';
  end if;
  if not exists (
    select 1 from private.e2e_devices d
    where d.user_id = to_user and d.device_id = to_device
  ) then
    delete from private.e2e_resend r
      where r.message_id = message and r.user_id = to_user and r.device_id = to_device;
    raise exception 'not_allowed';
  end if;
  if kind not in (2, 3) or char_length(body) not between 1 and 100000 then raise exception 'invalid_message'; end if;
  delete from private.message_envelopes e where e.message_id = message and e.user_id = to_user and e.device_id = to_device;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body, from_device, from_user)
    values (message, to_user, to_device, kind, body,
      case when uid = m.sender_id then nullif(device, m.sender_device) else device end,
      case when uid = m.sender_id then null else uid end);
  delete from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device;
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message;
  perform private.hint(m.conversation_id, 'message', change);
end $$;

create or replace function private.e2e_pending(device int) returns setof uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  return query
    select e.message_id
    from private.message_envelopes e
    join private.messages m on m.id = e.message_id
    where e.user_id = uid
      and e.device_id = device
      and m.deleted_at is null
      and private.e2e_may_open(uid, m)
    limit 300;
end $$;

create or replace function private.e2e_envelopes(device int, messages uuid[]) returns table (
  message_id uuid, sender_id uuid, sender_device int, kind smallint, body text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query
    select e.message_id, coalesce(e.from_user, m.sender_id), coalesce(e.from_device, m.sender_device), e.kind, e.body
    from private.message_envelopes e
    join private.messages m on m.id = e.message_id
    where e.user_id = uid
      and e.device_id = device
      and e.message_id = any (messages)
      and m.deleted_at is null
      and private.e2e_may_open(uid, m);
end $$;

create or replace function private.e2e_unanswerable(device int, messages uuid[]) returns setof uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query
    select r.message_id
    from private.e2e_resend r
    join private.messages m on m.id = r.message_id
    where r.user_id = uid
      and r.device_id = device
      and r.message_id = any (messages)
      and not exists (
        select 1 from private.message_envelopes e
        where e.message_id = m.id and e.user_id = uid and e.device_id = device
          and (e.from_device is not null or e.from_user is not null)
      )
      and not exists (
        select 1 from private.e2e_devices d
        where d.created_at <= m.sent_at
          and not (d.user_id = uid and d.device_id = device)
          and (d.user_id = m.sender_id or d.user_id = uid)
          and (d.user_id = uid or not private.is_blocked_between(uid, d.user_id))
          and private.e2e_had_message(d.user_id, d.device_id, m)
      );
end $$;

-- Advance joined_at when re-adding a departed group member or Close Friend so they cannot request messages sent
-- while they were removed, and clear stale resend requests on Close Friend removal.
create or replace function private.add_group_members(conversation uuid, members uuid[]) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted uuid[];
  member uuid;
  change bigint;
  group_title text;
  adder public.profiles;
begin
  perform private.require_admin(conversation, uid);
  wanted := array(select distinct x from unnest(coalesce(members, '{}')) x
    where x is not null and not private.is_active_member(conversation, x));
  if cardinality(wanted) = 0 then return; end if;
  perform private.check_rate(uid, 'add_group_members', 50, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null)
      + cardinality(wanted) > private.group_max() then
    raise exception 'group_full';
  end if;
  select coalesce(nullif(c.title, ''), 'a group') into group_title from private.conversations c where c.id = conversation;
  select p.* into adder from public.profiles p where p.id = uid;
  foreach member in array wanted loop
    perform private.check_can_add(uid, member);
    change := private.group_notice(conversation, uid, jsonb_build_object('k', 'added', 'user', member, 'name', private.name_of(member)));
    insert into private.conversation_members (conversation_id, user_id, accepted, admin, joined_at)
      values (conversation, member, true, false, now())
      on conflict (conversation_id, user_id) do update
        set left_seq = null, admin = false, removed = false, declined = false, accepted = true, joined_at = now();
    perform private.queue_alert_push(
      member, 'social', 'group_added',
      '👥 Added to ' || group_title,
      coalesce(nullif(adder.display_name, ''), '@' || coalesce(adder.username, 'A friend')) || ' added you to ' || group_title || '.',
      'conversation',
      'group_added:' || conversation::text || ':' || member::text || ':' || change::text,
      conversation,
      adder.avatar_path
    );
  end loop;
  perform private.hint(conversation, 'message', change);
end $$;

create or replace function private.set_close_friend_v2(target uuid, is_close boolean)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  cf_story uuid;
begin
  perform private.set_close_friend(target, is_close);
  select c.id into cf_story from private.conversations c where c.close_story_of = uid;
  if cf_story is not null then
    if is_close and target <> private.relay_id() then
      insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq, joined_at)
      values (cf_story, target, true, false, null, now())
      on conflict (conversation_id, user_id) do update
        set accepted = true, declined = false, left_seq = null, joined_at = now();
    else
      update private.conversation_members
      set declined = true, left_seq = 0
      where conversation_id = cf_story and user_id = target;
      delete from private.e2e_resend r
      using private.messages m
      where r.message_id = m.id and m.conversation_id = cf_story and r.user_id = target;
    end if;
  end if;
end $function$;

-- Lock down new internal helpers.
revoke all on function private.e2e_may_request(uuid, private.messages) from public, anon, authenticated;
revoke all on function private.e2e_may_open(uuid, private.messages) from public, anon, authenticated;

-- Purge any pre-existing resend requests that are no longer authorized.
delete from private.e2e_resend r
using private.messages m
where r.message_id = m.id
  and (m.deleted_at is not null or m.type <> 'encrypted' or not private.e2e_may_request(r.user_id, m));
