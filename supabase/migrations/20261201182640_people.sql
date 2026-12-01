-- Message requests and private names.

alter table private.conversation_members
  -- False while someone new is waiting for an answer.
  add column accepted boolean not null default true,
  -- Said no. The other person is not told, and stays out of sight until this person opens the chat.
  add column declined boolean not null default false,
  -- What this person calls the other one. Never shown to anyone else.
  add column nickname text check (char_length(nickname) between 1 and 50);

-- Chats that exist stay as they are, except empty ones the other person has never seen.
update private.conversation_members m set accepted = false
  from private.conversations c
  where c.id = m.conversation_id and c.last_message_at is null and c.created_by is not null and m.user_id <> c.created_by;

alter type public.inbox_card add attribute accepted boolean, add attribute other_accepted boolean, add attribute nickname text;

create function private.all_accepted(conversation uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select not exists (
    select 1 from private.conversation_members m where m.conversation_id = conversation and not m.accepted)
$$;

-- Whoever has not answered a request does nothing in it, so nothing shows that they saw it.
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
end $$;

-- Someone who has not accepted is not seen online.
create or replace function private.can_see_presence(viewer uuid, target uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
      select 1 from private.conversation_members x
      join private.conversation_members y on y.conversation_id = x.conversation_id
      where x.user_id = viewer and y.user_id = target and y.accepted)
    and not private.is_blocked_between(viewer, target)
    and coalesce((select s.share_last_seen from public.user_settings s where s.user_id = target), false)
$$;

-- Typing
create or replace function private.may_send(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then private.is_member(private.topic_id(topic, 'conversation'), (select auth.uid()))
      and private.all_accepted(private.topic_id(topic, 'conversation'))
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      and (select s.share_last_seen from public.user_settings s where s.user_id = (select auth.uid()))
  end, false)
$$;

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
    -- Choosing to write to someone undoes having declined them, and needs no answer if nothing was sent yet.
    update private.conversation_members m set declined = false,
        accepted = m.accepted or (select c.last_message_at is null from private.conversations c where c.id = result)
      where m.conversation_id = result and m.user_id = uid and (m.declined or not m.accepted);
    return result;
  end if;

  perform private.check_rate(uid, 'open_direct_conversation', 20, interval '1 hour');
  insert into private.conversations (direct_key, created_by) values (key, uid)
    on conflict (direct_key) do nothing returning id into result;
  if result is null then
    select c.id into result from private.conversations c where c.direct_key = key;
  else
    insert into private.conversation_members (conversation_id, user_id, accepted)
      values (result, uid, true), (result, other, false);
  end if;
  return result;
end $$;

create or replace function private.get_inbox() returns setof public.inbox_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      coalesce(case when o.accepted then o.last_delivered_seq end, 0), coalesce(case when o.accepted then o.shared_read_seq end, 0),
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = o.user_id
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined and (c.last_message_at is not null or me.accepted);
end $$;

-- Reading a request tells the sender nothing.
create or replace function private.mark(conversation uuid, up_to bigint, is_read boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  shares boolean := coalesce((select s.share_read_receipts from public.user_settings s where s.user_id = uid), true);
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
      shared_read_seq = case when is_read and shares then greatest(m.shared_read_seq, least(up_to, newest)) else m.shared_read_seq end
    where m.conversation_id = conversation and m.user_id = uid
    returning m.* into after;
  if after.accepted and (before.last_delivered_seq <> after.last_delivered_seq or before.shared_read_seq <> after.shared_read_seq) then
    perform private.hint(conversation, 'receipt', 0);
  elsif before.last_read_seq <> after.last_read_seq or before.last_delivered_seq <> after.last_delivered_seq then
    -- Only the reader's own devices need to know.
    perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
  end if;
end $$;

create or replace function private.post_message(
  message uuid, conversation uuid, kind text, body text, media jsonb, reply_to uuid, is_forwarded boolean)
returns public.message_card language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  saved private.messages;
  checked jsonb;
  change bigint;
begin
  if message is null then raise exception 'invalid_message'; end if;
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;

  -- A retry of something already sent.
  select m.* into saved from private.messages m where m.id = message;
  if found then
    if saved.sender_id is distinct from uid or saved.conversation_id <> conversation then
      raise exception 'invalid_message';
    end if;
    return private.card(saved, uid);
  end if;

  if kind is null or kind not in ('text', 'image', 'video', 'file') then raise exception 'invalid_message'; end if;
  if char_length(body) > 4000 or (kind = 'text' and char_length(btrim(coalesce(body, ''))) = 0) then
    raise exception 'invalid_text';
  end if;
  perform private.check_can_reach(conversation, uid);
  -- To someone who has not answered: a few words only.
  if not private.all_accepted(conversation) then
    if kind <> 'text' then raise exception 'not_accepted'; end if;
    if (select count(*) from private.messages m where m.conversation_id = conversation and m.sender_id = uid) >= 5 then
      raise exception 'not_accepted';
    end if;
  end if;
  if reply_to is not null and not exists (
      select 1 from private.messages m where m.id = reply_to and m.conversation_id = conversation) then
    raise exception 'invalid_reply';
  end if;
  if kind <> 'text' then checked := private.check_media(conversation, uid, message, kind, media); end if;

  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':send', 0));
  if (select count(*) from private.messages m
      where m.sender_id = uid and m.sent_at > clock_timestamp() - interval '10 seconds') >= 20 then
    raise exception 'rate_limited';
  end if;

  change := private.next_change(conversation);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text, media, reply_to_id, forwarded)
    values (message, conversation, change, change, uid, kind,
      case when kind = 'text' then body else nullif(btrim(coalesce(body, '')), '') end,
      checked, reply_to, coalesce(is_forwarded, false))
    returning * into saved;
  update private.conversations set last_message_at = saved.sent_at where id = conversation;
  perform private.hint(conversation, 'message', change);
  return private.card(saved, uid);
exception when unique_violation then
  -- Two copies of the same send arrived together.
  select m.* into saved from private.messages m where m.id = message and m.sender_id = uid and m.conversation_id = conversation;
  if not found then raise exception 'invalid_message'; end if;
  return private.card(saved, uid);
end $$;

create or replace function private.can_add_media(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  conversation uuid := private.media_conversation(object_name);
  uid uuid := (select auth.uid());
begin
  if conversation is null or uid is null or split_part(object_name, '/', 2) <> uid::text
    or not private.is_member(conversation, uid) then return false; end if;
  perform private.check_can_reach(conversation, uid);
  return private.all_accepted(conversation);
exception when others then
  return false;
end $$;

-- Notifications use the private name, and never carry the words of a request.
create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then new.type else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      -- A request is announced once, without its words.
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;

create or replace function private.queue_call_push() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if not exists (select 1 from private.devices d where d.user_id = new.callee_id) then return null; end if;
  if tg_op = 'INSERT' then
    insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
      select 'call', new.callee_id, jsonb_build_object('callId', new.id, 'conversationId', new.conversation_id,
          'callerId', new.caller_id, 'callerAvatar', coalesce(p.avatar_path, ''), 'video', new.video::text, 'missed', (new.state = 'ended')::text,
          'callerName', coalesce((select m.nickname from private.conversation_members m
            where m.conversation_id = new.conversation_id and m.user_id = new.callee_id), nullif(p.display_name, ''), p.username, ''),
          'expiresAt', (extract(epoch from new.expires_at) * 1000)::bigint::text),
        'call:' || new.id
      from public.profiles p join public.user_settings s on s.user_id = new.callee_id
      where p.id = new.caller_id and s.notify_calls
      on conflict (dedupe_key) do nothing;
  else
    -- Stop ringing: answered here or elsewhere, or over.
    update private.push_outbox o set done_at = now() where o.done_at is null and o.dedupe_key = 'call:' || new.id;
    insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
      select 'call_over', new.callee_id, jsonb_build_object('callId', new.id, 'conversationId', new.conversation_id,
          'callerId', new.caller_id, 'callerAvatar', coalesce(p.avatar_path, ''), 'video', new.video::text, 'outcome', coalesce(new.outcome, 'answered'),
          'callerName', coalesce((select m.nickname from private.conversation_members m
            where m.conversation_id = new.conversation_id and m.user_id = new.callee_id), nullif(p.display_name, ''), p.username, '')),
        'call_over:' || new.id
      from public.profiles p join public.user_settings s on s.user_id = new.callee_id
      where p.id = new.caller_id and s.notify_calls
      on conflict (dedupe_key) do nothing;
  end if;
  return null;
end $$;

create or replace function private.call_card(c private.calls, uid uuid) returns public.call_card
language sql stable security definer set search_path = '' as $$
  select (c.id, c.conversation_id, c.caller_id, c.callee_id, c.caller_device, c.callee_device,
    c.video, c.state, c.outcome, c.created_at, c.accepted_at, c.ended_at,
    p.username, coalesce((select m.nickname from private.conversation_members m
      where m.conversation_id = c.conversation_id and m.user_id = uid), p.display_name), p.avatar_path)::public.call_card
  from (select case when c.caller_id = uid then c.callee_id else c.caller_id end as other) o
  left join public.profiles p on p.id = o.other
$$;

-- No calls to someone who has not accepted.
create function private.check_call_accepted() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if not private.all_accepted(new.conversation_id) then raise exception 'not_accepted'; end if;
  return new;
end $$;
create trigger check_call_accepted before insert on private.calls
  for each row execute function private.check_call_accepted();

-- Answering ----------------------------------------------------------------------------------------
create function private.accept_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.conversation_members m set accepted = true, declined = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
  perform private.hint(conversation, 'receipt', 0);
end $$;

create function private.decline_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.conversation_members m set declined = true
    where m.conversation_id = conversation and m.user_id = uid and not m.accepted;
  if not found then raise exception 'not_found'; end if;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
end $$;

-- Only this person's own devices hear of it.
create function private.set_nickname(conversation uuid, name text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted text := nullif(btrim(regexp_replace(coalesce(name, ''), '[[:cntrl:]]', '', 'g')), '');
begin
  if char_length(wanted) > 50 then raise exception 'invalid_nickname'; end if;
  update private.conversation_members m set nickname = wanted
    from private.conversations c
    where c.id = m.conversation_id and c.type = 'direct' and m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
end $$;

create function public.accept_request(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.accept_request($1) $$;
create function public.decline_request(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.decline_request($1) $$;
create function public.set_nickname(conversation_id uuid, nickname text) returns void
language sql security invoker set search_path = '' as $$ select private.set_nickname($1, $2) $$;

revoke execute on function
  private.all_accepted(uuid), private.check_call_accepted(), private.accept_request(uuid), private.decline_request(uuid),
  private.set_nickname(uuid, text), public.accept_request(uuid), public.decline_request(uuid), public.set_nickname(uuid, text)
from public, anon, authenticated;
grant execute on function
  private.accept_request(uuid), private.decline_request(uuid), private.set_nickname(uuid, text),
  public.accept_request(uuid), public.decline_request(uuid), public.set_nickname(uuid, text)
to authenticated;

-- A reply to a document names it.
create or replace function private.card(m private.messages, uid uuid) returns public.message_card
language sql stable security definer set search_path = '' as $$
  select (
    m.id, m.conversation_id, m.seq, m.change_seq, m.sender_id, m.type,
    case when h.hidden then null else m.text end,
    m.reply_to_id, r.sender_id, r.type, case when h.hidden or r.deleted_at is not null or rh.hidden then null else left(coalesce(r.text, case when r.type = 'file' then r.media ->> 'file_name' end), 200) end,
    m.forwarded,
    case when h.hidden then '{}'::jsonb else coalesce((
      select jsonb_object_agg(g.emoji, g.users) from (
        select x.emoji, jsonb_agg(x.user_id order by x.at) as users
        from private.message_reactions x where x.message_id = m.id group by x.emoji) g), '{}'::jsonb) end,
    m.sent_at, m.edited_at, m.deleted_at, h.hidden,
    case when h.hidden then null else m.media end)::public.message_card
  from (select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = m.id) as hidden) h
  left join private.messages r on r.id = m.reply_to_id
  left join lateral (
    select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = r.id) as hidden) rh on true
$$;

-- Photos and videos sent in HD say so.
create or replace function private.check_media(conversation uuid, uid uuid, message uuid, kind text, media jsonb) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  prefix text := conversation || '/' || uid || '/' || message || '/';
  path text := media ->> 'path';
  thumb text := media ->> 'thumb_path';
  stored jsonb;
  size bigint;
  mime text;
begin
  if jsonb_typeof(media) is distinct from 'object' or path is null or not starts_with(path, prefix)
    or private.media_conversation(path) is null then raise exception 'invalid_media'; end if;
  select o.metadata into stored from storage.objects o where o.bucket_id = 'chat-media' and o.name = path;
  if not found then raise exception 'invalid_media'; end if;
  size := (stored ->> 'size')::bigint;
  mime := coalesce(stored ->> 'mimetype', '');
  if kind = 'image' and (mime not in ('image/jpeg', 'image/png', 'image/webp', 'image/gif') or size > 10 * 1024 * 1024) then
    raise exception 'invalid_media';
  end if;
  if kind = 'video' and mime <> 'video/mp4' then raise exception 'invalid_media'; end if;
  if thumb is not null then
    if not starts_with(thumb, prefix) or private.media_conversation(thumb) is null
      or not exists (
        select 1 from storage.objects o where o.bucket_id = 'chat-media' and o.name = thumb
          and o.metadata ->> 'mimetype' in ('image/jpeg', 'image/webp') and (o.metadata ->> 'size')::bigint < 512 * 1024) then
      raise exception 'invalid_media';
    end if;
  end if;
  return jsonb_strip_nulls(jsonb_build_object(
    'path', path, 'thumb_path', thumb, 'mime_type', mime, 'size_bytes', size,
    'file_name', left(coalesce(nullif(btrim(media ->> 'file_name'), ''), 'file'), 200),
    'width', private.whole(media ->> 'width', 20000), 'height', private.whole(media ->> 'height', 20000),
    'duration_ms', private.whole(media ->> 'duration_ms', 86400000),
    'hd', case when kind <> 'file' and media ->> 'hd' = 'true' then true end));
end $$;
