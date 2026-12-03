-- Stories: photos and videos (or a few words) that friends can see for 24 hours. Each person's story is a hidden
-- chat whose members are them and their friends, kept in step with friendships. Only its owner posts; everything
-- is end-to-end encrypted like any chat, and goes only to phones on 0.18.0 or later (e2e level 5). Stories never
-- show in the chat list and send no pushes. Who saw one comes from read receipts.

alter table private.conversations drop constraint conversations_type_check;
alter table private.conversations add constraint conversations_type_check check (type in ('direct', 'group', 'story'));
alter table private.conversations add column story_of uuid unique references auth.users (id) on delete cascade;
alter table private.conversations add constraint story_has_owner check ((type = 'story') = (story_of is not null));

create function private.story_level() returns int language sql immutable set search_path = '' as $$ select 5 $$;
-- Phones that can see stories.
create function private.sees_stories(level int) returns boolean language sql immutable set search_path = '' as $$
  select coalesce(level, 0) >= private.story_level()
$$;

-- Only the owner posts, and only encrypted.
create function private.stories_owner_only() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  owner uuid := (select c.story_of from private.conversations c where c.id = new.conversation_id);
begin
  if owner is not null and (new.sender_id is distinct from owner or new.type <> 'encrypted') then
    raise exception 'not_allowed';
  end if;
  return new;
end $$;
create trigger stories_owner_only before insert on private.messages
  for each row execute function private.stories_owner_only();

-- Encrypted messages: an envelope for every phone of every current member. A story goes only to phones that
-- can see stories, and may go to none yet (no friend has updated).
create or replace function private.check_envelopes(conversation uuid, uid uuid, device integer, envelopes jsonb) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  story boolean := (select c.type = 'story' from private.conversations c where c.id = conversation);
  wanted text[];
  given text[];
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array'
      or jsonb_array_length(envelopes) not between (case when story then 0 else 1 end) and 400 then
    raise exception 'invalid_message';
  end if;
  if not story and not exists (select 1 from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
      where m.conversation_id = conversation and d.user_id <> uid and m.left_seq is null) then
    raise exception 'no_keys';
  end if;
  select coalesce(array_agg(k order by k), '{}') into wanted from (
    select d.user_id::text || ':' || d.device_id::text k
    from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
    where m.conversation_id = conversation and m.left_seq is null and not (d.user_id = uid and d.device_id = device)
      and (not story or private.sees_stories(d.level))) s;
  select coalesce(array_agg(k order by k), '{}') into given from (
    select (e ->> 'user') || ':' || (e ->> 'device') k from jsonb_array_elements(envelopes) e) s;
  if wanted <> given then raise exception 'devices_changed'; end if;
  if exists (select 1 from jsonb_array_elements(envelopes) e
      where (e ->> 'kind') not in ('2', '3') or char_length(coalesce(e ->> 'body', '')) not between 1 and 100000) then
    raise exception 'invalid_message';
  end if;
end $$;

-- send_encrypted checks the count before check_envelopes does; a story may have no envelopes.
create or replace function private.send_encrypted(message uuid, conversation uuid, device integer, envelopes jsonb, reply_to uuid, is_forwarded boolean, files jsonb)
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

-- Stories send no pushes; the rest as before.
create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
  chat private.conversations;
begin
  select c.* into chat from private.conversations c where c.id = new.conversation_id;
  if chat.type = 'story' then return null; end if;
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'seq', new.seq::text, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker'
            when new.type = 'gif' then coalesce(new.media ->> 'kind', 'gif') else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text,
        'groupName', case when chat.type = 'group' then coalesce(chat.title, '') end),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and m.left_seq is null
      -- A call announces itself.
      and new.type not in ('call', 'notice')
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      -- A request is announced once, without its words.
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;

-- The chat list never has stories in it (older apps would show them as chats); get_stories lists them instead.
-- Same rows as get_inbox, for chats of one type.
create function private.inbox_of(uid uuid, story boolean) returns setof public.inbox_card
language sql stable security definer set search_path = '' as $$
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      case when c.type <> 'direct' then coalesce(g.delivered, 0) else coalesce(case when o.accepted then o.last_delivered_seq end, 0) end,
      case when c.type <> 'direct' then coalesce(g.seen, 0) else coalesce(case when o.accepted then o.shared_read_seq end, 0) end,
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.seq <= coalesce(me.left_seq, u.seq)
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds,
      c.title,
      -- Who is in a group; who sees my story (only I am told).
      case when c.type = 'group' or c.story_of = uid then (select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a where a.conversation_id = c.id and a.left_seq is null) end,
      me.admin, me.left_seq is not null
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    -- A story is told by whose it is.
    left join public.profiles p on p.id = coalesce(o.user_id, c.story_of)
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined and (c.type = 'story') = story
      and (story or c.last_message_at is not null or me.accepted)
      -- A deleted chat comes back with the next message.
      and (story or not me.removed or l.card is not null)
$$;

create or replace function private.get_inbox() returns setof public.inbox_card
language sql stable security definer set search_path = '' as $$
  select * from private.inbox_of(private.require_user(), false)
$$;

-- My story and my friends' stories, for phones that can see them.
create function private.get_stories() returns setof public.inbox_card
language sql stable security definer set search_path = '' as $$
  select * from private.inbox_of(private.require_user(), true)
$$;

-- My story's chat, made the first time (with all my friends in it).
create function private.my_story() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  story uuid;
begin
  select c.id into story from private.conversations c where c.story_of = uid;
  if story is not null then return story; end if;
  insert into private.conversations (type, story_of, disappear_seconds) values ('story', uid, 86400)
    on conflict (story_of) do nothing returning id into story;
  if story is null then return (select c.id from private.conversations c where c.story_of = uid); end if;
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (story, uid, true, true);
  insert into private.conversation_members (conversation_id, user_id, accepted)
    select story, case when f.a = uid then f.b else f.a end, true from private.friends f where f.a = uid or f.b = uid
    on conflict do nothing;
  return story;
end $$;

-- Friends see each other's stories; when they stop being friends (or one blocks the other), they don't.
create function private.stories_follow_friends() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if tg_op = 'INSERT' then
    insert into private.conversation_members (conversation_id, user_id, accepted)
      select c.id, case when c.story_of = new.a then new.b else new.a end, true
      from private.conversations c where c.story_of in (new.a, new.b)
      on conflict do nothing;
    return null;
  end if;
  delete from private.conversation_members m using private.conversations c
    where m.conversation_id = c.id
      and ((c.story_of = old.a and m.user_id = old.b) or (c.story_of = old.b and m.user_id = old.a));
  return null;
end $$;
create trigger stories_follow_friends after insert or delete on private.friends
  for each row execute function private.stories_follow_friends();

create function public.get_stories() returns setof public.inbox_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_stories() $$;
create function public.my_story() returns uuid
language sql security invoker set search_path = '' as $$ select private.my_story() $$;

revoke execute on function
  private.story_level(), private.sees_stories(int), private.stories_owner_only(), private.inbox_of(uuid, boolean),
  private.get_stories(), private.my_story(), private.stories_follow_friends(),
  public.get_stories(), public.my_story()
from public, anon;
grant execute on function private.get_stories(), private.my_story(), public.get_stories(), public.my_story() to authenticated;
