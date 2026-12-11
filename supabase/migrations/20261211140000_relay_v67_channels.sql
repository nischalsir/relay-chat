-- Relay v67: channels.
--
-- A channel is one person (its admins) posting to many followers: shops, schools, creators.
-- People apply for a channel; a Relay admin approves it in the app; on approval the applicant's friends become
-- followers. Anyone can then find a channel by name and follow it, and unfollow at any time.
--
-- Channel posts are readable by the server (like the Relay chat and stories), not end-to-end encrypted: a channel
-- can have thousands of followers and new followers see what came before. The app says so in the channel.
-- Followers never see each other: no member list, no presence, no keys, and reactions are counted, not named.
--
-- Old app versions don't know channels, so they never get them: get_inbox leaves channels out, new apps call
-- get_inbox_v2, and channel pushes go only to phones on 2.5.0 or newer.

-- Data -----------------------------------------------------------------------------------------------------------
alter table private.conversations drop constraint conversations_type_check;
alter table private.conversations add constraint conversations_type_check
  check (type = any (array['direct', 'group', 'story', 'channel', 'saved']));
alter table private.conversations add column if not exists about text
  check (about is null or char_length(about) <= 300);
create index if not exists conversations_channels on private.conversations (type) where type = 'channel';

create table private.channel_requests (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 1 and 50),
  about text check (about is null or char_length(about) <= 300),
  status text not null default 'pending' check (status in ('pending', 'approved', 'rejected')),
  reason text check (reason is null or char_length(reason) <= 300),
  channel_id uuid references private.conversations (id) on delete set null,
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  decided_by uuid references auth.users (id) on delete set null
);
create unique index channel_requests_one_open on private.channel_requests (user_id) where status = 'pending';
create index channel_requests_status on private.channel_requests (status, created_at);
alter table private.channel_requests enable row level security;

create function private.channel_max() returns integer
language sql immutable set search_path = '' as $$ select 5000 $$;

create function private.is_channel(conversation uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.conversations c where c.id = conversation and c.type = 'channel')
$$;

-- "2.10.0" is newer than "2.9.3". Anything unreadable counts as old.
create function private.version_at_least(have text, want text) returns boolean
language plpgsql immutable set search_path = '' as $$
begin
  return string_to_array(regexp_replace(coalesce(have, ''), '[^0-9.].*$', ''), '.')::int[]
    >= string_to_array(want, '.')::int[];
exception when others then
  return false;
end $$;

-- Who may do what ------------------------------------------------------------------------------------------------
-- Posting, editing, pinning and timers: in a channel only its admins.
create or replace function private.check_can_reach(conversation uuid, uid uuid)
 returns void
 language plpgsql
 stable security definer
 set search_path to ''
as $function$
declare
  other uuid;
  other_accepted boolean;
  kind text := (select c.type from private.conversations c where c.id = conversation);
begin
  if kind = 'group' then
    if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
    return;
  end if;
  if kind = 'channel' then
    if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
    if not coalesce((select m.admin from private.conversation_members m
        where m.conversation_id = conversation and m.user_id = uid), false) then
      raise exception 'not_admin';
    end if;
    return;
  end if;
  if not coalesce((select m.accepted from private.conversation_members m
      where m.conversation_id = conversation and m.user_id = uid), false) then
    raise exception 'not_accepted';
  end if;
  if kind <> 'direct' then return; end if;
  select m.user_id, m.accepted into other, other_accepted from private.conversation_members m
    where m.conversation_id = conversation and m.user_id <> uid;
  if other is null then raise exception 'not_found'; end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  -- Friends can always reach each other; a non-friend can send a message request while the other has not accepted yet.
  -- Former friends (both previously accepted, now unfriended) must become friends again to write.
  if other_accepted and not private.are_friends(uid, other) then raise exception 'not_friends'; end if;
end $function$;

-- Reacting: any follower of a channel; elsewhere the same as writing.
create function private.check_can_react(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if private.is_channel(conversation) then
    if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
    return;
  end if;
  perform private.check_can_reach(conversation, uid);
end $$;

create or replace function private.set_reaction(message uuid, new_emoji text)
 returns message_card
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if new_emoji is not null and char_length(new_emoji) not between 1 and 32 then raise exception 'invalid_emoji'; end if;
  perform private.check_can_react(m.conversation_id, uid);
  perform private.check_rate(uid, 'set_reaction', 60, interval '1 minute');
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message and x.deleted_at is null returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  if new_emoji is null then
    delete from private.message_reactions r where r.message_id = message and r.user_id = uid;
  else
    insert into private.message_reactions (message_id, user_id, emoji) values (message, uid, new_emoji)
      on conflict (message_id, user_id) do update set emoji = excluded.emoji;
  end if;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

-- The last word on what goes into a channel, whatever function wrote it.
create function private.channels_admin_only() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if not private.is_channel(new.conversation_id) then return new; end if;
  if new.type in ('encrypted', 'call') or new.media ->> 'once' = 'true' then raise exception 'not_allowed'; end if;
  if not exists (select 1 from private.conversation_members m
      where m.conversation_id = new.conversation_id and m.user_id = new.sender_id and m.admin and m.left_seq is null) then
    raise exception 'not_admin';
  end if;
  return new;
end $$;
create trigger channels_admin_only before insert on private.messages
  for each row execute function private.channels_admin_only();

-- Followers stay strangers to each other ---------------------------------------------------------------------------
create or replace function private.card(m private.messages, uid uuid)
 returns message_card
 language sql
 stable security definer
 set search_path to ''
as $function$
  select (
    m.id, m.conversation_id, m.seq, m.change_seq, m.sender_id, m.type,
    case when h.hidden then null else m.text end,
    m.reply_to_id, r.sender_id, r.type, case when h.hidden or r.deleted_at is not null or rh.hidden then null else left(coalesce(r.text, case when r.type = 'file' then r.media ->> 'file_name' end), 200) end,
    m.forwarded,
    case when h.hidden then '{}'::jsonb else coalesce((
      select jsonb_object_agg(g.emoji, g.users) from (
        -- In a channel each reaction is counted; only my own shows who made it.
        select x.emoji, jsonb_agg(case when not h.channel or x.user_id = uid then x.user_id
            else '00000000-0000-0000-0000-000000000000'::uuid end order by x.at) as users
        from private.message_reactions x where x.message_id = m.id group by x.emoji) g), '{}'::jsonb) end,
    m.sent_at, m.edited_at, m.deleted_at, h.hidden,
    case when h.hidden then null else m.media end,
    exists (select 1 from private.starred s where s.user_id = uid and s.message_id = m.id),
    m.expires_at,
    case when h.hidden or m.deleted_at is not null then null else m.preview end)::public.message_card
  from (select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = m.id) as hidden,
          exists (select 1 from private.conversations c where c.id = m.conversation_id and c.type = 'channel') as channel) h
  left join private.messages r on r.id = m.reply_to_id
  left join lateral (
    select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = r.id) as hidden) rh on true
$function$;

create or replace function private.can_see_presence(viewer uuid, target uuid)
 returns boolean
 language sql
 stable security definer
 set search_path to ''
as $function$
  select exists (
      select 1 from private.conversation_members x
      join private.conversation_members y on y.conversation_id = x.conversation_id
      join private.conversations c on c.id = x.conversation_id
      where x.user_id = viewer and y.user_id = target and x.left_seq is null and y.left_seq is null
        and not x.declined and not y.declined and y.accepted
        and c.type <> 'channel'
        and (c.type <> 'direct' or private.are_friends(viewer, target)))
    and not private.is_blocked_between(viewer, target)
    and coalesce((select s.share_last_seen from public.user_settings s where s.user_id = target), false)
$function$;

create or replace function private.may_see_keys(uid uuid, other uuid)
 returns boolean
 language sql
 stable security definer
 set search_path to ''
as $function$
  select uid = other or (
    not private.is_blocked_between(uid, other)
    and exists (select 1 from private.conversation_members a join private.conversation_members b on a.conversation_id = b.conversation_id
      join private.conversations c on c.id = a.conversation_id
      where a.user_id = uid and b.user_id = other and a.left_seq is null and b.left_seq is null and c.type <> 'channel'))
$function$;

create or replace function private.shares_conversation(a uuid, b uuid)
 returns boolean
 language sql
 stable security definer
 set search_path to ''
as $function$
  select exists (
    select 1 from private.conversation_members x
    join private.conversation_members y on y.conversation_id = x.conversation_id
    join private.conversations c on c.id = x.conversation_id
    where x.user_id = a and y.user_id = b and c.type <> 'channel')
$function$;

-- Who read a post is not shared in a channel.
create or replace function private.group_message_info(message uuid)
 returns table(user_id uuid, display_name text, delivered_at timestamp with time zone, read_at timestamp with time zone)
 language plpgsql
 stable security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id is distinct from uid or private.is_channel(m.conversation_id) then raise exception 'not_allowed'; end if;
  return query select x.user_id, private.name_of(x.user_id),
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id = x.user_id and l.kind = 'delivered' and l.up_to >= m.seq),
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id = x.user_id and l.kind = 'read' and l.up_to >= m.seq)
  from private.conversation_members x
  where x.conversation_id = m.conversation_id and x.user_id <> uid and x.left_seq is null
  order by x.joined_at, x.user_id;
end $function$;

-- Reading a channel tells only my own phones, not every follower.
create or replace function private.mark(conversation uuid, up_to bigint, is_read boolean)
 returns void
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  shares boolean := coalesce((select s.share_read_receipts from public.user_settings s where s.user_id = uid), true);
  channel boolean := private.is_channel(conversation);
  before private.conversation_members;
  after private.conversation_members;
  newest bigint;
begin
  select m.* into before from private.conversation_members m
    where m.conversation_id = conversation and m.user_id = uid for update;
  if not found then raise exception 'not_found'; end if;
  select coalesce(max(m.seq), 0) into newest from private.messages m where m.conversation_id = conversation;
  update private.conversation_members m set
      last_delivered_seq = greatest(m.last_delivered_seq, least(up_to, newest)),
      last_read_seq = case when is_read then greatest(m.last_read_seq, least(up_to, newest)) else m.last_read_seq end,
      shared_read_seq = case when is_read and shares and not channel then greatest(m.shared_read_seq, least(up_to, newest)) else m.shared_read_seq end
    where m.conversation_id = conversation and m.user_id = uid
    returning m.* into after;
  -- When it got there, for the sender's message info.
  if not channel and after.last_delivered_seq > before.last_delivered_seq then
    insert into private.receipt_log (conversation_id, user_id, kind, up_to, at) values (conversation, uid, 'delivered', after.last_delivered_seq, now());
  end if;
  if not channel and after.shared_read_seq > before.shared_read_seq then
    insert into private.receipt_log (conversation_id, user_id, kind, up_to, at) values (conversation, uid, 'read', after.shared_read_seq, now());
  end if;
  if not channel and after.accepted and (before.last_delivered_seq <> after.last_delivered_seq or before.shared_read_seq <> after.shared_read_seq) then
    perform private.hint(conversation, 'receipt', 0);
  elsif before.last_read_seq <> after.last_read_seq or before.last_delivered_seq <> after.last_delivered_seq then
    -- Only the reader's own devices need to know.
    perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
  end if;
end $function$;

-- A channel's photos stay for later followers.
create or replace function private.settle_files(message uuid)
 returns void
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare m private.messages;
begin
  select x.* into m from private.messages x where x.id = message;
  if not found or m.files_gone_at is not null or m.deleted_at is not null or m.media ->> 'path' is null or m.media ->> 'once' = 'true' then return; end if;
  if exists (select 1 from private.conversations c where c.id = m.conversation_id and (c.type in ('story', 'channel', 'saved') or c.close_story_of is not null)) then return; end if;
  if exists (select 1 from private.media_recipients r where r.message_id = message) then
    if exists (select 1 from private.media_recipients r where r.message_id = message
        and not exists (select 1 from private.media_receipts x where x.message_id = r.message_id and x.user_id = r.user_id and x.device_id = r.device_id)) then return; end if;
  elsif exists (select 1 from private.conversation_members c where c.conversation_id = m.conversation_id and c.user_id <> m.sender_id
      and not exists (select 1 from private.media_receipts x where x.message_id = message and x.user_id = c.user_id)) then return; end if;
  perform private.retire_files(message, true);
end $function$;

-- Pushes: a channel post comes from the channel, and only to apps that can open it.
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
        'senderName', case when chat.type = 'channel' then coalesce(chat.title, '')
          else coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, '') end,
        'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker'
            when new.type = 'gif' then coalesce(new.media ->> 'kind', 'gif') else new.type end else '' end,
        'request', (not m.accepted)::text,
        'senderAvatar', case when chat.type = 'channel' then '' else coalesce(sender.avatar_path, '') end,
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text,
        'groupName', case when chat.type = 'group' then coalesce(chat.title, '') end,
        'channel', case when chat.type = 'channel' then 'true' end),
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
      and exists (select 1 from private.devices d where d.user_id = m.user_id
        and (chat.type <> 'channel' or private.version_at_least(d.app_version, '2.5.0')))
    on conflict (dedupe_key) do nothing;
  return null;
end $function$;

-- Inbox: old apps don't get channels; new apps ask for them ------------------------------------------------------
create or replace function private.inbox_of(uid uuid, story boolean, with_channels boolean)
 returns setof inbox_card
 language sql
 stable security definer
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
      me.admin, me.left_seq is not null,
      me.pinned_at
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
      -- Channels and saved messages are new kinds of chat: apps older than 2.5.0 don't get them.
      and (with_channels or c.type not in ('channel', 'saved'))
      and (c.type = 'story' or c.close_story_of is not null) = story
      and (
        c.close_story_of is null
        or c.close_story_of = uid
        or (
          not private.is_blocked_between(uid, c.close_story_of)
          and private.are_friends(uid, c.close_story_of)
          and exists (select 1 from private.close_friends cf where cf.user_id = c.close_story_of and cf.friend_id = uid)
        )
      )
      and (story or c.last_message_at is not null or me.accepted)
      and (story or not me.removed or l.card is not null)
$function$;

create or replace function private.inbox_of(uid uuid, story boolean)
 returns setof inbox_card
 language sql
 stable security definer
 set search_path to ''
as $function$ select * from private.inbox_of(uid, story, false) $function$;

create function private.get_inbox_v2() returns setof inbox_card
language sql stable security definer set search_path = '' as $$
  select * from private.inbox_of(private.require_user(), false, true)
$$;

-- Applying, approving, following ------------------------------------------------------------------------------------
create function private.apply_channel(name text, about text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  request uuid;
begin
  name := btrim(coalesce(name, ''));
  about := nullif(btrim(coalesce(about, '')), '');
  if char_length(name) not between 1 and 50 then raise exception 'invalid_name'; end if;
  if char_length(coalesce(about, '')) > 300 then raise exception 'invalid_input'; end if;
  if exists (select 1 from private.channel_requests r where r.user_id = uid and r.status = 'pending') then
    raise exception 'already_applied';
  end if;
  perform private.check_rate(uid, 'apply_channel', 3, interval '1 day');
  insert into private.channel_requests (user_id, name, about) values (uid, name, about) returning id into request;
  perform private.relay_say(uid,
    'Thanks, we got your request for the channel "' || name || '". A person on the Relay team will look at it soon.',
    jsonb_build_object('k', 'system', 'channel_request', request));
  return request;
end $$;

-- My latest request, for the apply screen.
create function private.my_channel_request()
returns table (id uuid, name text, about text, status text, reason text, channel_id uuid, created_at timestamptz)
language sql stable security definer set search_path = '' as $$
  select r.id, r.name, r.about, r.status, r.reason, r.channel_id, r.created_at from private.channel_requests r
  where r.user_id = private.require_user() order by r.created_at desc limit 1
$$;

create function private.relay_admin_channel_requests(wanted text)
returns table (id uuid, user_id uuid, username text, display_name text, avatar_path text, friends int,
  name text, about text, status text, reason text, created_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_relay_admin(false);
  return query select r.id, r.user_id, p.username, p.display_name, p.avatar_path,
      (select count(*)::int from private.friends f where f.a = r.user_id or f.b = r.user_id),
      r.name, r.about, r.status, r.reason, r.created_at
    from private.channel_requests r join public.profiles p on p.id = r.user_id
    where r.status = coalesce(nullif(wanted, ''), 'pending')
    order by r.created_at limit 200;
end $$;

create function private.relay_admin_decide_channel(request uuid, approve boolean, why text) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin(false);
  r private.channel_requests;
  channel uuid;
  added int;
begin
  select x.* into r from private.channel_requests x where x.id = request for update;
  if not found then raise exception 'not_found'; end if;
  if r.status <> 'pending' then raise exception 'already_decided'; end if;
  why := nullif(btrim(coalesce(why, '')), '');
  if not coalesce(approve, false) then
    update private.channel_requests x set status = 'rejected', reason = left(why, 300), decided_at = now(), decided_by = admin
      where x.id = request;
    perform private.relay_say(r.user_id,
      'Your request for the channel "' || r.name || '" wasn''t approved.' || coalesce(' ' || why, ''),
      jsonb_build_object('k', 'system', 'channel_request', request));
    insert into private.relay_audit (actor, action, target_user, details)
      values (admin, 'channel_rejected', r.user_id, jsonb_build_object('request', request));
    return null;
  end if;

  insert into private.conversations (type, title, about, created_by, last_message_at)
    values ('channel', btrim(r.name), r.about, r.user_id, now()) returning id into channel;
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (channel, r.user_id, true, true);
  -- Their friends follow from the start, and can unfollow at any time.
  insert into private.conversation_members (conversation_id, user_id, accepted, admin)
    select channel, case when f.a = r.user_id then f.b else f.a end, true, false
    from private.friends f
    where (f.a = r.user_id or f.b = r.user_id)
      and case when f.a = r.user_id then f.b else f.a end <> private.relay_id()
      and not private.is_blocked_between(f.a, f.b)
    limit private.channel_max() - 1
    on conflict do nothing;
  get diagnostics added = row_count;
  update private.channel_requests x set status = 'approved', channel_id = channel, decided_at = now(), decided_by = admin
    where x.id = request;
  perform private.relay_say(r.user_id,
    'Your channel "' || r.name || '" is ready. ' || added || ' of your friends follow it already. Open it in Chats to post.',
    jsonb_build_object('k', 'system', 'channel_request', request, 'channel', channel));
  insert into private.relay_audit (actor, action, target_user, details)
    values (admin, 'channel_approved', r.user_id, jsonb_build_object('request', request, 'channel', channel, 'followers', added));
  perform private.hint(channel, 'message', 0);
  return channel;
end $$;

create function private.follow_channel(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_channel(channel) then raise exception 'not_found'; end if;
  if private.is_active_member(channel, uid) then return; end if;
  perform private.check_rate(uid, 'follow_channel', 60, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = channel and m.left_seq is null)
      >= private.channel_max() then
    raise exception 'channel_full';
  end if;
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (channel, uid, true, false)
    on conflict (conversation_id, user_id) do update set left_seq = null, removed = false, declined = false, accepted = true, admin = false;
  perform realtime.send(jsonb_build_object('conversation_id', channel, 'change_seq', 0), 'message', 'user:' || uid, true);
end $$;

-- Unfollowing removes me entirely, so following again shows everything again.
create function private.unfollow_channel(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  me private.conversation_members;
begin
  if not private.is_channel(channel) then raise exception 'not_found'; end if;
  select m.* into me from private.conversation_members m where m.conversation_id = channel and m.user_id = uid;
  if not found then return; end if;
  if me.admin and not exists (select 1 from private.conversation_members m
      where m.conversation_id = channel and m.admin and m.user_id <> uid and m.left_seq is null) then
    raise exception 'last_admin';
  end if;
  delete from private.message_reactions x using private.messages m
    where x.message_id = m.id and m.conversation_id = channel and x.user_id = uid;
  delete from private.conversation_members m where m.conversation_id = channel and m.user_id = uid;
  perform realtime.send(jsonb_build_object('conversation_id', channel, 'change_seq', 0), 'message', 'user:' || uid, true);
end $$;

-- One channel, for its page and for a shared link.
create function private.get_channel(channel uuid)
returns table (id uuid, title text, about text, followers int, following boolean, admin boolean)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select c.id, c.title, c.about,
      (select count(*)::int from private.conversation_members m where m.conversation_id = c.id and m.left_seq is null),
      exists (select 1 from private.conversation_members m where m.conversation_id = c.id and m.user_id = uid and m.left_seq is null),
      coalesce((select m.admin from private.conversation_members m where m.conversation_id = c.id and m.user_id = uid), false)
    from private.conversations c where c.id = channel and c.type = 'channel';
end $$;

create function private.search_channels(words text)
returns table (id uuid, title text, about text, followers int, following boolean)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  pattern text;
begin
  words := btrim(coalesce(words, ''));
  if char_length(words) < 2 then return; end if;
  pattern := '%' || replace(replace(replace(left(words, 50), '\', '\\'), '%', '\%'), '_', '\_') || '%';
  return query select c.id, c.title, c.about, f.n,
      exists (select 1 from private.conversation_members m where m.conversation_id = c.id and m.user_id = uid and m.left_seq is null)
    from private.conversations c
    cross join lateral (select count(*)::int as n from private.conversation_members m
      where m.conversation_id = c.id and m.left_seq is null) f
    where c.type = 'channel' and c.title ilike pattern
    order by f.n desc, c.title limit 30;
end $$;

-- An admin can describe the channel.
create function private.set_channel_about(channel uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_channel(channel) then raise exception 'not_found'; end if;
  perform private.check_can_reach(channel, uid);
  words := nullif(btrim(coalesce(words, '')), '');
  if char_length(coalesce(words, '')) > 300 then raise exception 'invalid_input'; end if;
  update private.conversations c set about = words where c.id = channel;
end $$;

-- Public names -----------------------------------------------------------------------------------------------------
create function public.get_inbox_v2() returns setof inbox_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_inbox_v2() $$;
create function public.apply_channel(name text, about text) returns uuid
language sql security invoker set search_path = '' as $$ select private.apply_channel($1, $2) $$;
create function public.my_channel_request()
returns table (id uuid, name text, about text, status text, reason text, channel_id uuid, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.my_channel_request() $$;
create function public.relay_admin_channel_requests(wanted text)
returns table (id uuid, user_id uuid, username text, display_name text, avatar_path text, friends int,
  name text, about text, status text, reason text, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.relay_admin_channel_requests($1) $$;
create function public.relay_admin_decide_channel(request_id uuid, approve boolean, reason text) returns uuid
language sql security invoker set search_path = '' as $$ select private.relay_admin_decide_channel($1, $2, $3) $$;
create function public.follow_channel(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.follow_channel($1) $$;
create function public.unfollow_channel(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.unfollow_channel($1) $$;
create function public.get_channel(conversation_id uuid)
returns table (id uuid, title text, about text, followers int, following boolean, admin boolean)
language sql stable security invoker set search_path = '' as $$ select * from private.get_channel($1) $$;
create function public.search_channels(words text)
returns table (id uuid, title text, about text, followers int, following boolean)
language sql stable security invoker set search_path = '' as $$ select * from private.search_channels($1) $$;
create function public.set_channel_about(conversation_id uuid, about text) returns void
language sql security invoker set search_path = '' as $$ select private.set_channel_about($1, $2) $$;

-- Grants -----------------------------------------------------------------------------------------------------------
revoke execute on function
  private.channel_max(), private.is_channel(uuid), private.version_at_least(text, text), private.check_can_react(uuid, uuid),
  private.channels_admin_only(), private.inbox_of(uuid, boolean, boolean), private.get_inbox_v2(),
  private.apply_channel(text, text), private.my_channel_request(), private.relay_admin_channel_requests(text),
  private.relay_admin_decide_channel(uuid, boolean, text), private.follow_channel(uuid), private.unfollow_channel(uuid),
  private.get_channel(uuid), private.search_channels(text), private.set_channel_about(uuid, text),
  public.get_inbox_v2(), public.apply_channel(text, text), public.my_channel_request(),
  public.relay_admin_channel_requests(text), public.relay_admin_decide_channel(uuid, boolean, text),
  public.follow_channel(uuid), public.unfollow_channel(uuid), public.get_channel(uuid), public.search_channels(text),
  public.set_channel_about(uuid, text)
from public, anon, authenticated;
grant execute on function
  private.get_inbox_v2(), private.apply_channel(text, text), private.my_channel_request(),
  private.relay_admin_channel_requests(text), private.relay_admin_decide_channel(uuid, boolean, text),
  private.follow_channel(uuid), private.unfollow_channel(uuid), private.get_channel(uuid), private.search_channels(text),
  private.set_channel_about(uuid, text),
  public.get_inbox_v2(), public.apply_channel(text, text), public.my_channel_request(),
  public.relay_admin_channel_requests(text), public.relay_admin_decide_channel(uuid, boolean, text),
  public.follow_channel(uuid), public.unfollow_channel(uuid), public.get_channel(uuid), public.search_channels(text),
  public.set_channel_about(uuid, text)
to authenticated;
