-- Friends. Only friends can chat or call each other; someone new is added as a friend first, and talks once accepted.
-- Chats that already go both ways become friendships, and waiting message requests become friend requests.

create table private.friends (
  a uuid not null references auth.users (id) on delete cascade,
  b uuid not null references auth.users (id) on delete cascade,
  since timestamptz not null default now(),
  primary key (a, b),
  check (a < b)
);
create index friends_b on private.friends (b);
alter table private.friends enable row level security;

create table private.friend_requests (
  sender_id uuid not null references auth.users (id) on delete cascade,
  recipient_id uuid not null references auth.users (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (sender_id, recipient_id),
  check (sender_id <> recipient_id)
);
create index friend_requests_recipient on private.friend_requests (recipient_id);
alter table private.friend_requests enable row level security;

create function private.are_friends(x uuid, y uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.friends f where f.a = least(x, y) and f.b = greatest(x, y))
$$;

-- The other person in a direct chat (null in any other chat).
create function private.other_member(conversation uuid, uid uuid) returns uuid
language sql stable security definer set search_path = '' as $$
  select m.user_id from private.conversation_members m
  join private.conversations c on c.id = m.conversation_id and c.type = 'direct'
  where m.conversation_id = conversation and m.user_id <> uid
$$;

-- Existing chats ----------------------------------------------------------------------------------
insert into private.friends (a, b)
  select least(x.user_id, y.user_id), greatest(x.user_id, y.user_id)
  from private.conversations c
  join private.conversation_members x on x.conversation_id = c.id
  join private.conversation_members y on y.conversation_id = c.id and x.user_id < y.user_id
  where c.type = 'direct' and x.accepted and y.accepted
    and not private.is_blocked_between(x.user_id, y.user_id)
  on conflict do nothing;

insert into private.friend_requests (sender_id, recipient_id, created_at)
  select x.user_id, y.user_id, coalesce(c.last_message_at, now())
  from private.conversations c
  join private.conversation_members x on x.conversation_id = c.id and x.accepted
  join private.conversation_members y on y.conversation_id = c.id and not y.accepted and not y.declined
  where c.type = 'direct' and c.last_message_at is not null
    and not private.is_blocked_between(x.user_id, y.user_id)
  on conflict do nothing;

-- Reaching someone --------------------------------------------------------------------------------
-- Everyone has answered, and in a direct chat the two are friends.
create or replace function private.all_accepted(conversation uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select not exists (
      select 1 from private.conversation_members m where m.conversation_id = conversation and not m.accepted)
    and coalesce((
      select private.are_friends(x.user_id, y.user_id) from private.conversations c
      join private.conversation_members x on x.conversation_id = c.id
      join private.conversation_members y on y.conversation_id = c.id and x.user_id < y.user_id
      where c.id = conversation and c.type = 'direct'), true)
$$;

create or replace function private.check_can_reach(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  other uuid;
begin
  if not coalesce((select m.accepted from private.conversation_members m
      where m.conversation_id = conversation and m.user_id = uid), false) then
    raise exception 'not_accepted';
  end if;
  if (select c.type from private.conversations c where c.id = conversation) <> 'direct' then return; end if;
  select m.user_id into other from private.conversation_members m
    where m.conversation_id = conversation and m.user_id <> uid;
  if other is null then raise exception 'not_found'; end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  if not private.are_friends(uid, other) then raise exception 'not_friends'; end if;
end $$;

-- A chat that exists can always be opened and read; a new one only with a friend.
create or replace function private.open_direct_conversation(other uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  key text;
  result uuid;
begin
  if other is null or other = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = other and p.username is not null) then
    raise exception 'not_found';
  end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  key := least(uid, other)::text || ':' || greatest(uid, other)::text;
  select c.id into result from private.conversations c where c.direct_key = key;
  if found then
    if private.are_friends(uid, other) then
      update private.conversation_members m set declined = false, accepted = true
        where m.conversation_id = result and m.user_id = uid and (m.declined or not m.accepted);
    end if;
    return result;
  end if;
  if not private.are_friends(uid, other) then raise exception 'not_friends'; end if;

  perform private.check_rate(uid, 'open_direct_conversation', 20, interval '1 hour');
  insert into private.conversations (direct_key, created_by) values (key, uid)
    on conflict (direct_key) do nothing returning id into result;
  if result is null then
    select c.id into result from private.conversations c where c.direct_key = key;
  else
    insert into private.conversation_members (conversation_id, user_id, accepted)
      values (result, uid, true), (result, other, true);
  end if;
  return result;
end $$;

-- Friendship --------------------------------------------------------------------------------------
create function private.tell_friends(x uuid, y uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform realtime.send('{}'::jsonb, 'friends', 'user:' || x, true);
  perform realtime.send('{}'::jsonb, 'friends', 'user:' || y, true);
end $$;

create function private.befriend(x uuid, y uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  chat uuid;
begin
  insert into private.friends (a, b) values (least(x, y), greatest(x, y)) on conflict do nothing;
  delete from private.friend_requests r
    where (r.sender_id = x and r.recipient_id = y) or (r.sender_id = y and r.recipient_id = x);
  -- Their chat, if there is one, is open both ways now.
  select c.id into chat from private.conversations c where c.direct_key = least(x, y)::text || ':' || greatest(x, y)::text;
  if chat is not null then
    update private.conversation_members m set accepted = true, declined = false
      where m.conversation_id = chat and (not m.accepted or m.declined);
    perform private.hint(chat, 'receipt', 0);
  end if;
  perform private.tell_friends(x, y);
end $$;

-- Asks to be friends; if they already asked, that makes it so. Says which.
create function private.add_friend(target uuid) returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sender public.profiles;
begin
  if target is null or target = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = target and p.username is not null) then
    raise exception 'not_found';
  end if;
  if private.is_blocked_between(uid, target) then raise exception 'blocked'; end if;
  if private.are_friends(uid, target) then return 'friends'; end if;
  if exists (select 1 from private.friend_requests r where r.sender_id = target and r.recipient_id = uid) then
    perform private.befriend(uid, target);
    perform private.queue_friend_push(uid, target, 'accepted');
    return 'friends';
  end if;
  if exists (select 1 from private.friend_requests r where r.sender_id = uid and r.recipient_id = target) then
    return 'requested';
  end if;
  perform private.check_rate(uid, 'add_friend', 50, interval '1 day');
  insert into private.friend_requests (sender_id, recipient_id) values (uid, target) on conflict do nothing;
  perform private.queue_friend_push(uid, target, 'request');
  perform private.tell_friends(uid, target);
  return 'requested';
end $$;

-- Saying no tells the sender nothing; their request just stays unanswered for them.
create function private.answer_friend(target uuid, yes boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (select 1 from private.friend_requests r where r.sender_id = target and r.recipient_id = uid) then
    raise exception 'not_found';
  end if;
  if yes then
    if private.is_blocked_between(uid, target) then raise exception 'blocked'; end if;
    perform private.befriend(uid, target);
    perform private.queue_friend_push(uid, target, 'accepted');
  else
    delete from private.friend_requests r where r.sender_id = target and r.recipient_id = uid;
    -- A waiting message request from them is put away too.
    update private.conversation_members m set declined = true
      from private.conversations c
      where c.id = m.conversation_id and c.direct_key = least(uid, target)::text || ':' || greatest(uid, target)::text
        and m.user_id = uid and not m.accepted;
    perform realtime.send('{}'::jsonb, 'friends', 'user:' || uid, true);
  end if;
end $$;

create function private.cancel_friend_request(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  delete from private.friend_requests r where r.sender_id = uid and r.recipient_id = target;
  if found then perform private.tell_friends(uid, target); end if;
end $$;

-- The chat stays, to read; nothing more can be sent in it until they are friends again.
create function private.remove_friend(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  delete from private.friends f where f.a = least(uid, target) and f.b = greatest(uid, target);
  if found then perform private.tell_friends(uid, target); end if;
end $$;

-- Friends, and requests both ways, newest first within each.
create type public.friend_card as (
  user_id uuid,
  username text,
  display_name text,
  avatar_path text,
  state text,
  since timestamptz,
  conversation_id uuid
);

create function private.get_friends() returns setof public.friend_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.avatar_path, x.state, x.since,
      (select c.id from private.conversations c where c.direct_key = least(uid, p.id)::text || ':' || greatest(uid, p.id)::text)
    from (
      select case when f.a = uid then f.b else f.a end as other, 'friend'::text as state, f.since
        from private.friends f where f.a = uid or f.b = uid
      union all
      select r.sender_id, 'incoming', r.created_at from private.friend_requests r where r.recipient_id = uid
      union all
      select r.recipient_id, 'outgoing', r.created_at from private.friend_requests r where r.sender_id = uid
    ) x
    join public.profiles p on p.id = x.other
    where not private.is_blocked_between(uid, p.id)
    order by x.since desc
    limit 2000;
end $$;

-- Blocking ends a friendship and any request between the two.
create function private.unfriend_on_block() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  delete from private.friends f where f.a = least(new.blocker_id, new.blocked_id) and f.b = greatest(new.blocker_id, new.blocked_id);
  delete from private.friend_requests r
    where (r.sender_id = new.blocker_id and r.recipient_id = new.blocked_id)
       or (r.sender_id = new.blocked_id and r.recipient_id = new.blocker_id);
  perform private.tell_friends(new.blocker_id, new.blocked_id);
  return null;
end $$;
create trigger unfriend_on_block after insert on public.blocks
  for each row execute function private.unfriend_on_block();

-- Older apps answer a message request: that answers the friend request too.
create or replace function private.accept_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  other uuid := private.other_member(conversation, uid);
begin
  update private.conversation_members m set accepted = true, declined = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
  if other is not null and exists (
      select 1 from private.friend_requests r where r.sender_id = other and r.recipient_id = uid) then
    perform private.befriend(uid, other);
  end if;
  perform private.hint(conversation, 'receipt', 0);
end $$;

create or replace function private.decline_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  other uuid := private.other_member(conversation, uid);
begin
  update private.conversation_members m set declined = true
    where m.conversation_id = conversation and m.user_id = uid and not m.accepted;
  if not found then raise exception 'not_found'; end if;
  if other is not null then
    delete from private.friend_requests r where r.sender_id = other and r.recipient_id = uid;
  end if;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
  perform realtime.send('{}'::jsonb, 'friends', 'user:' || uid, true);
end $$;

-- Notifications -----------------------------------------------------------------------------------
alter table private.push_outbox drop constraint push_outbox_kind_check;
alter table private.push_outbox add constraint push_outbox_kind_check
  check (kind in ('message', 'unsent', 'read', 'call', 'call_over', 'friend'));

-- "request": [who] wants to be friends with [whom]. "accepted": [who] said yes to [whom].
create function private.queue_friend_push(who uuid, whom uuid, what text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = who;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'friend', whom, jsonb_build_object(
        'what', what, 'senderId', who, 'senderName', coalesce(nullif(sender.display_name, ''), sender.username, ''),
        'senderAvatar', coalesce(sender.avatar_path, '')),
      'friend:' || what || ':' || who || ':' || whom || ':' || (extract(epoch from now()) / 3600)::bigint
    from public.user_settings s
    where s.user_id = whom and s.notify_messages
      and exists (select 1 from private.devices d where d.user_id = whom)
    on conflict (dedupe_key) do nothing;
end $$;

-- API ---------------------------------------------------------------------------------------------
create function public.add_friend(user_id uuid) returns text
language sql security invoker set search_path = '' as $$ select private.add_friend($1) $$;
create function public.answer_friend(user_id uuid, accept boolean) returns void
language sql security invoker set search_path = '' as $$ select private.answer_friend($1, $2) $$;
create function public.cancel_friend_request(user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.cancel_friend_request($1) $$;
create function public.remove_friend(user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.remove_friend($1) $$;
create function public.get_friends() returns setof public.friend_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_friends() $$;

revoke all on function
  private.are_friends(uuid, uuid), private.other_member(uuid, uuid), private.tell_friends(uuid, uuid),
  private.befriend(uuid, uuid), private.add_friend(uuid), private.answer_friend(uuid, boolean),
  private.cancel_friend_request(uuid), private.remove_friend(uuid), private.get_friends(),
  private.unfriend_on_block(), private.queue_friend_push(uuid, uuid, text),
  public.add_friend(uuid), public.answer_friend(uuid, boolean), public.cancel_friend_request(uuid),
  public.remove_friend(uuid), public.get_friends()
  from public, anon;
grant execute on function
  private.add_friend(uuid), private.answer_friend(uuid, boolean), private.cancel_friend_request(uuid),
  private.remove_friend(uuid), private.get_friends(),
  public.add_friend(uuid), public.answer_friend(uuid, boolean), public.cancel_friend_request(uuid),
  public.remove_friend(uuid), public.get_friends()
  to authenticated;
