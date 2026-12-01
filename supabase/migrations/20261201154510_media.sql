-- Photos, videos and documents. Files live in a private bucket; messages hold only their description.

alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check check (type in ('text', 'image', 'video', 'file'));
alter table private.messages add column media jsonb;
alter table private.messages add constraint messages_media_check check (
  (type = 'text' and media is null) or (type <> 'text' and (media is not null or deleted_at is not null)));

alter type public.message_card add attribute media jsonb;

insert into storage.buckets (id, name, public, file_size_limit)
values ('chat-media', 'chat-media', false, 50 * 1024 * 1024);

-- Files to remove once their message is gone. Storage must be told through its own API.
create table private.file_deletions (
  path text primary key,
  at timestamptz not null default now()
);
alter table private.file_deletions enable row level security;

-- Path: conversation/sender/message/file ------------------------------------------------------------
create function private.media_conversation(object_name text) returns uuid
language sql immutable set search_path = '' as $$
  select case when object_name ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[A-Za-z0-9._-]{1,80}$'
    then split_part(object_name, '/', 1)::uuid end
$$;

-- A member may read a file that a message still shows, and their own uploads.
create function private.can_read_media(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(private.is_member(private.media_conversation(object_name), (select auth.uid())), false)
    and (
      split_part(object_name, '/', 2) = (select auth.uid())::text
      or exists (
        select 1 from private.messages m
        where m.id = split_part(object_name, '/', 3)::uuid
          and m.deleted_at is null
          and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name)))
$$;

create function private.can_add_media(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  conversation uuid := private.media_conversation(object_name);
  uid uuid := (select auth.uid());
begin
  if conversation is null or uid is null or split_part(object_name, '/', 2) <> uid::text
    or not private.is_member(conversation, uid) then return false; end if;
  perform private.check_can_reach(conversation, uid);
  return true;
exception when others then
  return false;
end $$;

create policy "read chat media" on storage.objects for select to authenticated
  using (bucket_id = 'chat-media' and private.can_read_media(name));
create policy "add chat media" on storage.objects for insert to authenticated
  with check (bucket_id = 'chat-media' and private.can_add_media(name));

-- What the server trusts about an upload: its own record, not the sender's description.
create function private.check_media(conversation uuid, uid uuid, message uuid, kind text, media jsonb) returns jsonb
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
    'duration_ms', private.whole(media ->> 'duration_ms', 86400000)));
end $$;

create function private.whole(value text, most int) returns int
language sql immutable set search_path = '' as $$
  select case when value ~ '^\d{1,9}$' and value::int between 1 and most then value::int end
$$;

-- The card now carries media -----------------------------------------------------------------------
create or replace function private.card(m private.messages, uid uuid) returns public.message_card
language sql stable security definer set search_path = '' as $$
  select (
    m.id, m.conversation_id, m.seq, m.change_seq, m.sender_id, m.type,
    case when h.hidden then null else m.text end,
    m.reply_to_id, r.sender_id, r.type, case when h.hidden or r.deleted_at is not null or rh.hidden then null else left(r.text, 200) end,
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

-- Sending, for every kind --------------------------------------------------------------------------
create function private.post_message(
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

create or replace function private.send_message(message uuid, conversation uuid, body text, reply_to uuid, is_forwarded boolean)
returns public.message_card language sql security definer set search_path = '' as $$
  select * from private.post_message($1, $2, 'text', $3, null, $4, $5)
$$;

create function private.send_media_message(
  message uuid, conversation uuid, kind text, media jsonb, caption text, reply_to uuid, is_forwarded boolean)
returns public.message_card language plpgsql security definer set search_path = '' as $$
begin
  if kind = 'text' then raise exception 'invalid_message'; end if;
  return private.post_message(message, conversation, kind, caption, media, reply_to, is_forwarded);
end $$;
create function public.send_media_message(
  message_id uuid, conversation_id uuid, kind text, media jsonb, caption text default null,
  reply_to_id uuid default null, forwarded boolean default false)
returns setof public.message_card language sql security invoker set search_path = '' as $$
  select * from private.send_media_message($1, $2, $3, $4, $5, $6, $7)
$$;

-- Unsending also removes the files -----------------------------------------------------------------
create function private.drop_unsent_media() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if old.media is not null then
    insert into private.file_deletions (path)
      select p from unnest(array[old.media ->> 'path', old.media ->> 'thumb_path']) p where p is not null
      on conflict do nothing;
    new.media := null;
  end if;
  return new;
end $$;
create trigger drop_unsent_media before update on private.messages
  for each row when (old.deleted_at is null and new.deleted_at is not null)
  execute function private.drop_unsent_media();

-- Notifications name the kind when there is no text -----------------------------------------------
create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'senderId', new.sender_id,
        'senderName', coalesce(nullif(sender.display_name, ''), sender.username, ''), 'type', new.type,
        'preview', case when s.show_preview then left(coalesce(new.text, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;

-- Cleanup: files of unsent messages, and uploads no message has used after a day ----------------------
create function private.files_to_remove(batch int) returns setof text
language sql security definer set search_path = '' as $$
  (select d.path from private.file_deletions d order by d.at limit batch)
  union
  (select o.name from storage.objects o
    where o.bucket_id = 'chat-media' and o.created_at < now() - interval '1 day'
      and not exists (
        select 1 from private.messages m
        where m.media ->> 'path' = o.name or m.media ->> 'thumb_path' = o.name)
    limit batch)
$$;
create function private.files_removed(paths text[]) returns void
language sql security definer set search_path = '' as $$
  delete from private.file_deletions d where d.path = any (paths)
$$;
create function public.files_to_remove(batch int) returns setof text
language sql security invoker set search_path = '' as $$ select * from private.files_to_remove($1) $$;
create function public.files_removed(paths text[]) returns void
language sql security invoker set search_path = '' as $$ select private.files_removed($1) $$;
create index messages_media_path on private.messages ((media ->> 'path')) where media is not null;
create index messages_media_thumb on private.messages ((media ->> 'thumb_path')) where media is not null;

create function private.poke_cleanup() returns void
language plpgsql security definer set search_path = '' as $$
declare
  url text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'cleanup_url');
  secret text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_hook_secret');
begin
  if url is null or secret is null then return; end if;
  perform net.http_post(url := url, body := '{}'::jsonb,
    headers := jsonb_build_object('content-type', 'application/json', 'x-hook-secret', secret));
end $$;
select cron.schedule('storage-cleanup', '*/15 * * * *', $$ select private.poke_cleanup() $$);

-- Grants -------------------------------------------------------------------------------------------
revoke execute on function
  private.media_conversation(text), private.can_read_media(text), private.can_add_media(text), private.whole(text, int),
  private.check_media(uuid, uuid, uuid, text, jsonb), private.drop_unsent_media(), private.files_to_remove(int),
  private.files_removed(text[]), private.poke_cleanup(),
  private.post_message(uuid, uuid, text, text, jsonb, uuid, boolean),
  private.send_media_message(uuid, uuid, text, jsonb, text, uuid, boolean),
  public.send_media_message(uuid, uuid, text, jsonb, text, uuid, boolean),
  public.files_to_remove(int), public.files_removed(text[])
from public, anon, authenticated;
grant execute on function
  private.can_read_media(text), private.can_add_media(text),
  private.send_media_message(uuid, uuid, text, jsonb, text, uuid, boolean),
  public.send_media_message(uuid, uuid, text, jsonb, text, uuid, boolean)
to authenticated;
grant execute on function
  private.files_to_remove(int), private.files_removed(text[]), public.files_to_remove(int), public.files_removed(text[])
to service_role;
