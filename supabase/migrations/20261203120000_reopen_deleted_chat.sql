-- Opening a friend's chat brings it back if you had deleted it. Before, the chat stayed marked as removed, so the
-- chat list left it out and the phone could not show or send in it ("Item could not be found"). Its old messages
-- stay hidden; only the chat itself returns, as it does when a new message arrives.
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
    update private.conversation_members m set removed = false
      where m.conversation_id = result and m.user_id = uid and m.removed;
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

-- The friends list leaves out a chat you deleted, so the app opens it through open_direct_conversation (which brings it
-- back) instead of going straight to a chat the phone no longer has.
create or replace function private.get_friends() returns setof public.friend_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.avatar_path, x.state, x.since,
      (select c.id from private.conversations c
         join private.conversation_members me on me.conversation_id = c.id and me.user_id = uid and not me.removed
         where c.direct_key = least(uid, p.id)::text || ':' || greatest(uid, p.id)::text)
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
