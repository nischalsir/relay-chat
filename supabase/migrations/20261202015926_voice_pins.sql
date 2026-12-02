-- Voice messages, calls in the chat, pinned and starred messages, and search.

alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call'));

create function private.is_waveform(value jsonb) returns boolean
language sql immutable set search_path = '' as $$
  select jsonb_typeof(value) = 'array' and jsonb_array_length(value) between 1 and 64
    and not exists (
      select 1 from jsonb_array_elements(value) e
      where jsonb_typeof(e) <> 'number' or (e #>> '{}')::numeric not between 0 and 100)
$$;

-- Starred: private to whoever starred it.
create table private.starred (
  user_id uuid not null references auth.users (id) on delete cascade,
  message_id uuid not null references private.messages (id) on delete cascade,
  at timestamptz not null default now(),
  primary key (user_id, message_id)
);
create index starred_message on private.starred (message_id);
alter table private.starred enable row level security;

-- Pinned: one message at the top of a chat, the same for both people.
alter table private.conversations add column pinned_message_id uuid references private.messages (id) on delete set null;
create index conversations_pinned on private.conversations (pinned_message_id);
alter type public.message_card add attribute starred boolean;
alter type public.inbox_card add attribute pinned_message_id uuid;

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
    case when h.hidden then null else m.media end,
    exists (select 1 from private.starred s where s.user_id = uid and s.message_id = m.id))::public.message_card
  from (select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = m.id) as hidden) h
  left join private.messages r on r.id = m.reply_to_id
  left join lateral (
    select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = r.id) as hidden) rh on true
$$;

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
  if kind = 'voice' and (mime not in ('audio/mp4', 'audio/aac', 'audio/ogg', 'audio/mpeg', 'audio/webm') or size > 16 * 1024 * 1024) then
    raise exception 'invalid_media';
  end if;
  -- Nothing of a view-once picture may be seen before it is opened.
  if media ->> 'once' = 'true' then thumb := null; end if;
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
    'sticker', case when kind = 'image' and media ->> 'sticker' = 'true' and mime = 'image/webp' and size <= 1024 * 1024 then true end,
    'waveform', case when kind = 'voice' and private.is_waveform(media -> 'waveform') then media -> 'waveform' end,
    'once', case when kind in ('image', 'video', 'voice') and media ->> 'once' = 'true' then true end,
    'hd', case when kind <> 'file' and media ->> 'hd' = 'true' then true end));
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

  if kind is null or kind not in ('text', 'image', 'video', 'file', 'voice') then raise exception 'invalid_message'; end if;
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

create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'seq', new.seq::text, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker' else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      -- A call announces itself.
      and new.type <> 'call'
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      -- A request is announced once, without its words.
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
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
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id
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

-- Calls appear in their chat --------------------------------------------------------------------------
create function private.add_call_entry() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  change bigint;
begin
  change := private.next_change(new.conversation_id);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, media, sent_at)
    values (gen_random_uuid(), new.conversation_id, change, change, new.caller_id, 'call', jsonb_build_object(
      'call_id', new.id, 'video', new.video, 'outcome', new.outcome,
      'duration_seconds', coalesce(extract(epoch from (new.ended_at - new.accepted_at))::int, 0)), new.created_at);
  update private.conversations set last_message_at = greatest(last_message_at, new.created_at) where id = new.conversation_id;
  perform private.hint(new.conversation_id, 'message', change);
  return null;
end $$;
create trigger call_entry_on_end after update on private.calls
  for each row when (old.state <> 'ended' and new.state = 'ended') execute function private.add_call_entry();
create trigger call_entry_on_busy after insert on private.calls
  for each row when (new.state = 'ended') execute function private.add_call_entry();

-- An unsent message is no longer pinned.
create function private.unpin_unsent() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update private.conversations c set pinned_message_id = null where c.pinned_message_id = new.id;
  return null;
end $$;
create trigger unpin_unsent after update on private.messages
  for each row when (old.deleted_at is null and new.deleted_at is not null) execute function private.unpin_unsent();

create function private.set_star(message uuid, star boolean) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if star then
    insert into private.starred (user_id, message_id) values (uid, message) on conflict do nothing;
  else
    delete from private.starred s where s.user_id = uid and s.message_id = message;
  end if;
  -- So this person's other phones hear of it.
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message returning * into m;
  perform realtime.send(jsonb_build_object('conversation_id', m.conversation_id, 'change_seq', change), 'message', 'user:' || uid, true);
  return private.card(m, uid);
end $$;

create function private.pin_message(conversation uuid, message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if message is not null and not exists (
      select 1 from private.messages m where m.id = message and m.conversation_id = conversation and m.deleted_at is null) then
    raise exception 'not_found';
  end if;
  perform private.next_change(conversation);
  update private.conversations c set pinned_message_id = message where c.id = conversation;
  perform private.hint(conversation, 'receipt', 0);
end $$;

create function private.get_starred() returns table (conversation_id uuid, card public.message_card)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select m.conversation_id, private.card(m, uid) from private.starred s
    join private.messages m on m.id = s.message_id
    where s.user_id = uid and m.deleted_at is null and private.is_member(m.conversation_id, uid)
    order by s.at desc limit 300;
end $$;

-- Words, case ignored. Only what this person can still see.
create function private.search_messages(conversation uuid, words text) returns setof public.message_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted text := btrim(coalesce(words, ''));
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  if char_length(wanted) < 2 or char_length(wanted) > 100 then raise exception 'invalid_text'; end if;
  return query select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and m.deleted_at is null
      and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      and (m.text ilike '%' || replace(replace(replace(wanted, '\', '\\'), '%', '\%'), '_', '\_') || '%'
        or (m.type = 'file' and m.media ->> 'file_name' ilike '%' || replace(replace(replace(wanted, '\', '\\'), '%', '\%'), '_', '\_') || '%'))
    order by m.seq desc limit 50;
end $$;

create function public.set_star(message_id uuid, star boolean) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.set_star($1, $2) $$;
create function public.pin_message(conversation_id uuid, message_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.pin_message($1, $2) $$;
create function public.get_starred() returns table (conversation_id uuid, card public.message_card)
language sql security invoker set search_path = '' as $$ select * from private.get_starred() $$;
create function public.search_messages(conversation_id uuid, words text) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.search_messages($1, $2) $$;

revoke execute on function
  private.is_waveform(jsonb), private.add_call_entry(), private.unpin_unsent(), private.set_star(uuid, boolean),
  private.pin_message(uuid, uuid), private.get_starred(), private.search_messages(uuid, text),
  public.set_star(uuid, boolean), public.pin_message(uuid, uuid), public.get_starred(), public.search_messages(uuid, text)
from public, anon, authenticated;
grant execute on function
  private.set_star(uuid, boolean), private.pin_message(uuid, uuid), private.get_starred(), private.search_messages(uuid, text),
  public.set_star(uuid, boolean), public.pin_message(uuid, uuid), public.get_starred(), public.search_messages(uuid, text)
to authenticated;
