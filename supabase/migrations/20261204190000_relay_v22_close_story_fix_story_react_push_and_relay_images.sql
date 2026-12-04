-- 1) Fix Close Friends story creation to satisfy story_has_owner constraint
--    by using type = 'group' + close_story_of = uid, exposed as type = 'story' in inbox_of.
create or replace function private.my_close_story()
returns uuid
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  story uuid;
  cur_seq bigint;
begin
  select c.id, c.change_counter into story, cur_seq from private.conversations c where c.close_story_of = uid;
  if story is null then
    insert into private.conversations (type, close_story_of, title, disappear_seconds)
    values ('group', uid, 'close_friends', 86400)
    on conflict (close_story_of) where close_story_of is not null do nothing
    returning id, change_counter into story, cur_seq;
    if story is null then
      select c.id, c.change_counter into story, cur_seq from private.conversations c where c.close_story_of = uid;
    end if;
    insert into private.conversation_members (conversation_id, user_id, accepted, admin, declined, left_seq)
    values (story, uid, true, true, false, null)
    on conflict (conversation_id, user_id) do update set accepted = true, admin = true, declined = false, left_seq = null;
  end if;

  update private.conversation_members m
  set declined = true, left_seq = coalesce(m.left_seq, coalesce(cur_seq, 0))
  where m.conversation_id = story
    and m.user_id <> uid
    and not exists (
      select 1 from private.close_friends cf
      where cf.user_id = uid and cf.friend_id = m.user_id
        and exists (
          select 1 from private.friends f
          where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
        )
    );

  insert into private.conversation_members (conversation_id, user_id, accepted, declined, left_seq)
    select story, cf.friend_id, true, false, null
    from private.close_friends cf
    where cf.user_id = uid
      and exists (
        select 1 from private.friends f
        where (f.a = uid and f.b = cf.friend_id) or (f.b = uid and f.a = cf.friend_id)
      )
      and cf.friend_id <> private.relay_id()
    on conflict (conversation_id, user_id) do update
      set accepted = true, declined = false, left_seq = null;

  return story;
end $function$;

create or replace function private.inbox_of(uid uuid, story boolean)
returns setof public.inbox_card
language sql
stable
security definer
set search_path to ''
as $function$
    select c.id,
      case when c.close_story_of is not null then 'story' else c.type end,
      c.change_counter,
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
      case when c.close_story_of is not null then 'close_friends' else c.title end,
      case when c.type = 'group' or c.story_of = uid or c.close_story_of = uid then (select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a where a.conversation_id = c.id and a.left_seq is null and not a.declined) end,
      me.admin, me.left_seq is not null
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = coalesce(o.user_id, c.story_of, c.close_story_of)
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and c.close_story_of is null and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined
      and (c.type = 'story' or c.close_story_of is not null) = story
      and (story or c.last_message_at is not null or me.accepted)
      and (story or not me.removed or l.card is not null)
$function$;

create or replace function private.queue_message_push()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  sender public.profiles;
  chat private.conversations;
begin
  select c.* into chat from private.conversations c where c.id = new.conversation_id;
  if chat.type = 'story' or chat.close_story_of is not null then return null; end if;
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
      and new.type not in ('call', 'notice')
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $function$;

-- 2) Allow users to send photo/screenshot messages directly in the Official Relay Chat
create or replace function private.relay_guard()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
begin
  if new.type not in ('text', 'image') and new.sender_id is distinct from private.relay_id() then
    if exists (select 1 from private.relay_threads t where t.conversation_id = new.conversation_id) then
      raise exception 'relay_text_only';
    end if;
  end if;
  return new;
end $function$;

create or replace function private.relay_on_message()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  thread private.relay_threads;
begin
  if new.sender_id = private.relay_id() or new.type not in ('text', 'image') or new.deleted_at is not null then return null; end if;
  select t.* into thread from private.relay_threads t where t.conversation_id = new.conversation_id;
  if thread.user_id is null or thread.user_id <> new.sender_id then return null; end if;
  update private.relay_threads t set last_user_message_at = new.sent_at, resolved_at = null where t.user_id = thread.user_id;
  update private.conversation_members m set last_delivered_seq = greatest(m.last_delivered_seq, new.seq),
      last_read_seq = greatest(m.last_read_seq, new.seq), shared_read_seq = greatest(m.shared_read_seq, new.seq)
    where m.conversation_id = new.conversation_id and m.user_id = private.relay_id();
  perform private.hint(new.conversation_id, 'receipt', 0);
  if new.type = 'image' or thread.mode = 'admin' or not private.relay_feature('auto_replies') then
    update private.relay_threads t set needs_admin = true where t.user_id = thread.user_id;
    return null;
  end if;
  perform private.relay_answer(thread.user_id, new.text);
  return null;
end $function$;

-- 3) Push notifications for Story Reactions
create or replace function private.queue_story_reaction_push()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  msg private.messages;
  chat private.conversations;
  owner_id uuid;
  reactor public.profiles;
  dm_id uuid;
  nick text;
begin
  select m.* into msg from private.messages m where m.id = new.message_id;
  if msg.id is null or msg.deleted_at is not null then return null; end if;
  select c.* into chat from private.conversations c where c.id = msg.conversation_id;
  owner_id := coalesce(chat.story_of, chat.close_story_of);
  if owner_id is null or owner_id = new.user_id then return null; end if;
  if private.is_blocked_between(new.user_id, owner_id) then return null; end if;
  if not exists (
    select 1 from public.user_settings s where s.user_id = owner_id and s.notify_messages
  ) then return null; end if;
  if not exists (select 1 from private.devices d where d.user_id = owner_id) then return null; end if;

  select p.* into reactor from public.profiles p where p.id = new.user_id;
  select c.id into dm_id
  from private.conversations c
  join private.conversation_members m1 on m1.conversation_id = c.id and m1.user_id = owner_id
  join private.conversation_members m2 on m2.conversation_id = c.id and m2.user_id = new.user_id
  where c.type = 'direct'
  limit 1;

  if dm_id is not null then
    select m.nickname into nick from private.conversation_members m where m.conversation_id = dm_id and m.user_id = owner_id;
  end if;

  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
  values (
    'message',
    owner_id,
    jsonb_build_object(
      'conversationId', coalesce(dm_id, msg.conversation_id),
      'messageId', 'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji,
      'senderId', new.user_id,
      'senderName', coalesce(nick, nullif(reactor.display_name, ''), reactor.username, 'Someone'),
      'type', 'story_react',
      'request', 'false',
      'senderAvatar', coalesce(reactor.avatar_path, ''),
      'preview', 'Reacted ' || new.emoji || ' to your story',
      'sentAt', (extract(epoch from now()) * 1000)::bigint::text
    ),
    'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji
  )
  on conflict (dedupe_key) do nothing;
  return null;
end $function$;

do $$
begin
  if not exists (
    select 1 from pg_trigger where tgname = 'story_reaction_push' and tgrelid = 'private.message_reactions'::regclass
  ) then
    create trigger story_reaction_push
      after insert or update on private.message_reactions
      for each row execute function private.queue_story_reaction_push();
  end if;
end $$;
