-- Message requests for non-friends + mutual friends on friend requests.
--
-- 1. Anyone can open a direct chat with a non-friend and send up to 5 text-only message requests.
--    Calls, media, typing, online presence, and read receipts stay blocked until accepted.
--    Accepting a message request also makes the two friends.
--    Former friends (where both accepted previously and one later unfriended) still need to re-add.
-- 2. friend_card / get_friends now includes mutual_count and up to 2 mutual_avatars
--    (excluding the official Relay account and blocked users) for incoming/outgoing friend requests.

create or replace function private.open_direct_conversation(other uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  key text;
  result uuid;
  friends boolean;
  has_messages boolean;
  me_accepted boolean;
begin
  if other is null or other = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = other and p.username is not null) then
    raise exception 'not_found';
  end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  friends := private.are_friends(uid, other);
  key := least(uid, other)::text || ':' || greatest(uid, other)::text;
  select c.id, (c.last_message_at is not null) into result, has_messages
    from private.conversations c where c.direct_key = key;
  if found then
    update private.conversation_members m set removed = false
      where m.conversation_id = result and m.user_id = uid and m.removed;
    if friends then
      update private.conversation_members m set declined = false, accepted = true
        where m.conversation_id = result and m.user_id = uid and (m.declined or not m.accepted);
    else
      select m.accepted into me_accepted from private.conversation_members m
        where m.conversation_id = result and m.user_id = uid;
      if not has_messages and not coalesce(me_accepted, false) then
        -- Empty unstarted request chat: whoever opens it now becomes the requester.
        update private.conversation_members m set accepted = true, declined = false
          where m.conversation_id = result and m.user_id = uid;
        update private.conversation_members m set accepted = false, declined = false
          where m.conversation_id = result and m.user_id = other;
      else
        -- Re-opening a previously declined request brings it back so the user can view or accept it.
        update private.conversation_members m set declined = false
          where m.conversation_id = result and m.user_id = uid and m.declined;
      end if;
    end if;
    return result;
  end if;

  perform private.check_rate(uid, 'open_direct_conversation', 20, interval '1 hour');
  insert into private.conversations (direct_key, created_by) values (key, uid)
    on conflict (direct_key) do nothing returning id into result;
  if result is null then
    select c.id into result from private.conversations c where c.direct_key = key;
  else
    insert into private.conversation_members (conversation_id, user_id, accepted)
      values (result, uid, true), (result, other, friends);
  end if;
  return result;
end $$;

create or replace function private.check_can_reach(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  other uuid;
  other_accepted boolean;
begin
  if (select c.type from private.conversations c where c.id = conversation) = 'group' then
    if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
    return;
  end if;
  if not coalesce((select m.accepted from private.conversation_members m
      where m.conversation_id = conversation and m.user_id = uid), false) then
    raise exception 'not_accepted';
  end if;
  if (select c.type from private.conversations c where c.id = conversation) <> 'direct' then return; end if;
  select m.user_id, m.accepted into other, other_accepted from private.conversation_members m
    where m.conversation_id = conversation and m.user_id <> uid;
  if other is null then raise exception 'not_found'; end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  -- Friends can always reach each other; a non-friend can send a message request while the other has not accepted yet.
  -- Former friends (both previously accepted, now unfriended) must become friends again to write.
  if other_accepted and not private.are_friends(uid, other) then raise exception 'not_friends'; end if;
end $$;

-- Block encrypted file attachments until a message request is accepted.
create or replace function private.send_encrypted(
  message uuid, conversation uuid, device integer, envelopes jsonb, reply_to uuid, is_forwarded boolean, files jsonb)
returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sent public.message_card;
  existing private.messages;
  stored jsonb;
  shown text;
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array' or jsonb_array_length(envelopes) > 400 then
    raise exception 'invalid_message';
  end if;
  -- A retry of something already sent.
  select m.* into existing from private.messages m where m.id = message;
  if found then return private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded); end if;
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if files is not null and jsonb_typeof(files) = 'object' and not private.all_accepted(conversation) then
    raise exception 'not_accepted';
  end if;
  perform private.check_envelopes(conversation, uid, device, envelopes);
  if files is not null and jsonb_typeof(files) = 'object' then
    stored := jsonb_strip_nulls(jsonb_build_object(
      'path', private.check_encrypted_file(conversation, uid, message, files ->> 'path'),
      'thumb_path', private.check_encrypted_file(conversation, uid, message, files ->> 'thumb_path'),
      'once', case when files ->> 'once' = 'true' and files ->> 'path' is not null then true end));
    shown := private.check_encrypted_file(conversation, uid, message, files ->> 'preview_path');
    if stored = '{}'::jsonb then stored := null; end if;
  end if;
  sent := private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded);
  update private.messages x set sender_device = device, media = stored,
      preview = case when shown is null then null else jsonb_build_object('image_path', shown) end
    where x.id = message;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e;
  return private.card((select x from private.messages x where x.id = message), uid);
exception when invalid_text_representation or numeric_value_out_of_range then
  raise exception 'invalid_message';
end $$;

-- Calls stay friends-only without creating a message request conversation.
create or replace function private.start_call(call uuid, other uuid, with_video boolean, device text) returns public.call_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  conversation uuid;
  live private.calls;
  saved private.calls;
begin
  if call is null or with_video is null or device is null or char_length(device) not between 8 and 100 then
    raise exception 'invalid_call';
  end if;
  if other is null or other = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = other and p.username is not null) then
    raise exception 'not_found';
  end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  if not private.are_friends(uid, other) then raise exception 'not_friends'; end if;

  conversation := private.open_direct_conversation(other);
  perform private.lock_callers(uid, other);
  select c.* into saved from private.calls c where c.id = call;
  if found then
    if saved.caller_id <> uid then raise exception 'invalid_call'; end if;
    return private.call_card(saved, uid);
  end if;
  perform private.expire_calls();

  live := private.live_call_of(uid);
  if live.id is not null then
    -- Both called each other: there is one call, and it is already ringing here.
    if live.state = 'ringing' and live.caller_id = other then return private.call_card(live, uid); end if;
    raise exception 'in_call';
  end if;
  perform private.check_rate(uid, 'start_call', 30, interval '10 minutes');

  live := private.live_call_of(other);
  insert into private.calls (id, conversation_id, caller_id, callee_id, caller_device, video, state, outcome, ended_at, expires_at)
    values (call, conversation, uid, other, device, with_video,
      case when live.id is null then 'ringing' else 'ended' end,
      case when live.id is null then null else 'busy' end,
      case when live.id is null then null else now() end, now() + interval '45 seconds')
    returning * into saved;
  perform private.call_hint(saved, 'call');
  return private.call_card(saved, uid);
end $$;

-- Accepting a message request also makes the two friends.
create or replace function private.accept_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  other uuid := private.other_member(conversation, uid);
begin
  if other is not null and private.is_blocked_between(uid, other) then
    raise exception 'blocked';
  end if;
  update private.conversation_members m set accepted = true, declined = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
  if other is not null then
    perform private.befriend(uid, other);
  else
    perform private.hint(conversation, 'receipt', 0);
  end if;
end $$;

-- Mutual friends metadata on friend requests ------------------------------------------------------
alter type public.friend_card
  add attribute mutual_count integer,
  add attribute mutual_avatars jsonb;

create or replace function private.get_friends() returns setof public.friend_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  relay uuid := private.relay_id();
begin
  return query
    with my_friends as (
      select case when f.a = uid then f.b else f.a end as friend_id
      from private.friends f
      where (f.a = uid or f.b = uid)
        and case when f.a = uid then f.b else f.a end <> relay
    )
    select
      p.id,
      p.username,
      p.display_name,
      p.avatar_path,
      x.state,
      x.since,
      (select c.id from private.conversations c
         join private.conversation_members me on me.conversation_id = c.id and me.user_id = uid and not me.removed
         where c.direct_key = least(uid, p.id)::text || ':' || greatest(uid, p.id)::text),
      coalesce(mut.mutual_count, 0),
      coalesce(mut.mutual_avatars, '[]'::jsonb)
    from (
      select case when f.a = uid then f.b else f.a end as other, 'friend'::text as state, f.since
        from private.friends f where f.a = uid or f.b = uid
      union all
      select r.sender_id, 'incoming', r.created_at from private.friend_requests r where r.recipient_id = uid
      union all
      select r.recipient_id, 'outgoing', r.created_at from private.friend_requests r where r.sender_id = uid
    ) x
    join public.profiles p on p.id = x.other
    left join lateral (
      with shared as (
        select mf.friend_id, mp.display_name, mp.username, mp.avatar_path
        from my_friends mf
        join private.friends f2
          on f2.a = least(x.other, mf.friend_id)
         and f2.b = greatest(x.other, mf.friend_id)
        join public.profiles mp on mp.id = mf.friend_id
        where mf.friend_id <> x.other
          and not private.is_blocked_between(uid, mf.friend_id)
      )
      select
        (select count(*)::int from shared) as mutual_count,
        coalesce(
          (select jsonb_agg(
              jsonb_build_object(
                'name', coalesce(nullif(s.display_name, ''), s.username, ''),
                'avatar_path', s.avatar_path
              )
            )
           from (
             select display_name, username, avatar_path
             from shared
             order by (avatar_path is not null) desc, coalesce(nullif(display_name, ''), username, '') asc
             limit 2
           ) s),
          '[]'::jsonb
        ) as mutual_avatars
    ) mut on x.state in ('incoming', 'outgoing')
    where not private.is_blocked_between(uid, p.id)
    order by x.since desc
    limit 2000;
end $$;

create or replace function public.get_friends() returns setof public.friend_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_friends() $$;
