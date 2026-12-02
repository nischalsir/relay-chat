-- Chat files move to Cloudflare R2 and leave it once every phone that should get them has them, or after 30 days.
-- The database decides who may upload or download (the media-link function signs the links) and which files go.
-- Old files stay in Supabase Storage until they are delivered, unsent or 30 days old.

-- What was uploaded, by whom. The media-link function marks it done once it has seen the file in R2.
create table private.uploads (
  path text primary key,
  -- Kept when the uploader deletes their account: the file is still theirs to deliver, and still in R2.
  user_id uuid references auth.users (id) on delete set null,
  size bigint not null check (size between 1 and 52428800),
  mime text not null check (char_length(mime) between 1 and 100),
  at timestamptz not null default now(),
  done boolean not null default false
);
alter table private.uploads enable row level security;

-- Which phones must have a message's files before they leave the server (encrypted messages), and which have them.
create table private.media_recipients (
  message_id uuid not null references private.messages (id) on delete cascade,
  user_id uuid not null,
  device_id int not null,
  primary key (message_id, user_id, device_id)
);
alter table private.media_recipients enable row level security;
create table private.media_receipts (
  message_id uuid not null references private.messages (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  device_id int not null default 0,
  at timestamptz not null default now(),
  primary key (message_id, user_id, device_id)
);
alter table private.media_receipts enable row level security;

alter table private.messages add column files_gone_at timestamptz;
alter table private.file_deletions add column store text not null default 'supabase' check (store in ('supabase', 'r2'));

-- Old phones uploaded straight into Supabase Storage. Everyone updates: that door closes.
drop policy "add chat media" on storage.objects;

-- Uploading ------------------------------------------------------------------------------------------------
create function private.allow_upload(path text, size bigint, mime text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  existing private.uploads;
begin
  if path is null or not private.can_add_media(path) then raise exception 'invalid_media'; end if;
  if size is null or size < 1 then raise exception 'invalid_media'; end if;
  if size > 52428800 then raise exception 'too_large'; end if;
  if mime is null or char_length(mime) not between 1 and 100 then raise exception 'invalid_media'; end if;
  select u.* into existing from private.uploads u where u.path = allow_upload.path;
  -- A finished file is never replaced.
  if found and existing.done then raise exception 'invalid_media'; end if;
  insert into private.uploads as u (path, user_id, size, mime) values (allow_upload.path, uid, allow_upload.size, allow_upload.mime)
    on conflict on constraint uploads_pkey do update set size = excluded.size, mime = excluded.mime, at = now();
end $$;

-- False, and forgotten, when the file in R2 is not the one that was asked for.
create function private.upload_done(path text, size bigint) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  existing private.uploads;
begin
  select u.* into existing from private.uploads u where u.path = upload_done.path for update;
  if not found then return false; end if;
  if existing.size is distinct from upload_done.size then
    -- Whatever did arrive goes too.
    insert into private.file_deletions (path, store) values (upload_done.path, 'r2') on conflict do nothing;
    delete from private.uploads u where u.path = upload_done.path;
    return false;
  end if;
  update private.uploads u set done = true where u.path = upload_done.path;
  return true;
end $$;

-- An upload's size and type, if it is finished and belongs to this person.
create function private.uploaded(path text, uid uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('size', u.size, 'mimetype', u.mime) from private.uploads u
  where u.path = uploaded.path and u.user_id = uploaded.uid and u.done
$$;

-- Deleting ---------------------------------------------------------------------------------------------------
create function private.queue_files(paths text[]) returns void
language sql security definer set search_path = '' as $$
  insert into private.file_deletions (path, store)
    select p, case when exists (select 1 from private.uploads u where u.path = p) then 'r2' else 'supabase' end
    from unnest(paths) p where p is not null
  on conflict do nothing
$$;

create function private.retire_files(message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  m private.messages;
begin
  select x.* into m from private.messages x where x.id = message for update;
  if not found or m.files_gone_at is not null then return; end if;
  perform private.queue_files(array[m.media ->> 'path', m.media ->> 'thumb_path', m.preview ->> 'image_path']);
  update private.messages x set files_gone_at = now() where x.id = message;
end $$;

-- Every phone that must get it has it: the files can go.
create function private.settle_files(message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  m private.messages;
begin
  select x.* into m from private.messages x where x.id = message;
  if not found or m.files_gone_at is not null or m.deleted_at is not null or m.media ->> 'path' is null
    or m.media ->> 'once' = 'true' then return; end if;
  if exists (select 1 from private.media_recipients r where r.message_id = message) then
    if exists (select 1 from private.media_recipients r where r.message_id = message
        and not exists (select 1 from private.media_receipts x
          where x.message_id = r.message_id and x.user_id = r.user_id and x.device_id = r.device_id)) then return; end if;
  elsif exists (select 1 from private.conversation_members c where c.conversation_id = m.conversation_id and c.user_id <> m.sender_id
      and not exists (select 1 from private.media_receipts x where x.message_id = message and x.user_id = c.user_id)) then
    return;
  end if;
  perform private.retire_files(message);
end $$;

-- Recorded when an encrypted message with files gets its envelopes (also a phone that asks again later).
create function private.note_media_recipient() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into private.media_recipients (message_id, user_id, device_id)
    select new.message_id, new.user_id, new.device_id from private.messages m
    where m.id = new.message_id and m.media ->> 'path' is not null
  on conflict do nothing;
  return null;
end $$;
create trigger note_media_recipient after insert on private.message_envelopes
  for each row execute function private.note_media_recipient();

-- Downloading ------------------------------------------------------------------------------------------------
-- As before, but a message whose sender has deleted their account (sender_id null) stays readable: the view-once
-- test used to come out null there, which hid every file that person had sent.
create or replace function private.can_read_media(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(private.is_member(private.media_conversation(object_name), (select auth.uid())), false)
    and (
      (split_part(object_name, '/', 2) = (select auth.uid())::text and not exists (
        select 1 from private.messages s where s.id = split_part(object_name, '/', 3)::uuid and s.media ->> 'once' = 'true'))
      or exists (
        select 1 from private.messages m
        where m.id = split_part(object_name, '/', 3)::uuid
          and m.deleted_at is null
          -- Whoever sent it cannot look again.
          and not coalesce(m.media ->> 'once' = 'true' and m.sender_id = (select auth.uid()), false)
          and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name or m.preview ->> 'image_path' = object_name)))
$$;

create function private.allow_download(path text) returns text
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_user();
  if path is null or not coalesce(private.can_read_media(path), false) then raise exception 'not_found'; end if;
  if exists (select 1 from private.file_deletions d where d.path = allow_download.path)
    or exists (select 1 from private.messages m
      where m.id = split_part(allow_download.path, '/', 3)::uuid and m.files_gone_at is not null) then
    raise exception 'gone';
  end if;
  return case when exists (select 1 from private.uploads u where u.path = allow_download.path) then 'r2' else 'supabase' end;
end $$;

create function private.media_received(path text, device int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  message uuid;
begin
  if path is null or not coalesce(private.can_read_media(path), false) then return; end if;
  select m.id into message from private.messages m
    where m.id = split_part(media_received.path, '/', 3)::uuid and m.media ->> 'path' = media_received.path
      and m.media ->> 'once' is distinct from 'true' and m.files_gone_at is null
    -- Phones reporting at the same moment take turns, so the last one sees all the others' receipts.
    for update;
  if message is null then return; end if;
  insert into private.media_receipts (message_id, user_id, device_id) values (message, uid, coalesce(device, 0))
    on conflict do nothing;
  perform private.settle_files(message);
end $$;

-- 30 days ---------------------------------------------------------------------------------------------------
create function private.expire_files() returns void
language plpgsql security definer set search_path = '' as $$
declare
  message uuid;
begin
  for message in select m.id from private.messages m
      where m.files_gone_at is null and m.deleted_at is null and m.sent_at < now() - interval '30 days'
        and (m.media ->> 'path' is not null or m.media ->> 'thumb_path' is not null or m.preview ->> 'image_path' is not null) loop
    perform private.retire_files(message);
  end loop;
end $$;
select cron.schedule('expire-files', '37 3 * * *', 'select private.expire_files()');

-- Unsending also removes the files, wherever they are ---------------------------------------------------------
create or replace function private.drop_unsent_media() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if old.media is not null then
    if old.files_gone_at is null then
      perform private.queue_files(array[old.media ->> 'path', old.media ->> 'thumb_path']);
    end if;
    new.media := null;
  end if;
  return new;
end $$;

-- Cleanup: queued files, R2 uploads no message used after a day, and the old Supabase leftovers -----------------
drop function public.files_to_remove(int);
drop function private.files_to_remove(int);
create function private.files_to_remove(batch int) returns table (path text, store text)
language sql security definer set search_path = '' as $$
  (select d.path, d.store from private.file_deletions d order by d.at limit batch)
  union
  (select u.path, 'r2' from private.uploads u
    where u.at < now() - interval '1 day'
      and not exists (select 1 from private.file_deletions d where d.path = u.path)
      and not exists (
        select 1 from private.messages m
        where m.media ->> 'path' = u.path or m.media ->> 'thumb_path' = u.path
          or (m.deleted_at is null and m.preview ->> 'image_path' = u.path))
    limit batch)
  union
  (select o.name, 'supabase' from storage.objects o
    where o.bucket_id = 'chat-media' and o.created_at < now() - interval '1 day'
      and not exists (
        select 1 from private.messages m
        where m.media ->> 'path' = o.name or m.media ->> 'thumb_path' = o.name
          or (m.deleted_at is null and m.preview ->> 'image_path' = o.name))
    limit batch)
$$;
create function public.files_to_remove(batch int) returns table (path text, store text)
language sql security invoker set search_path = '' as $$ select * from private.files_to_remove($1) $$;

create or replace function private.files_removed(paths text[]) returns void
language sql security definer set search_path = '' as $$
  delete from private.file_deletions d where d.path = any (paths);
  delete from private.uploads u where u.path = any (paths);
$$;

-- Wrappers ---------------------------------------------------------------------------------------------------
create function public.allow_upload(path text, size bigint, mime text) returns void
language sql security invoker set search_path = '' as $$ select private.allow_upload($1, $2, $3) $$;
create function public.upload_done(path text, size bigint) returns boolean
language sql security invoker set search_path = '' as $$ select private.upload_done($1, $2) $$;
create function public.allow_download(path text) returns text
language sql security invoker set search_path = '' as $$ select private.allow_download($1) $$;
create function public.media_received(path text, device_id int default null) returns void
language sql security invoker set search_path = '' as $$ select private.media_received($1, $2) $$;

-- The checks now ask private.uploads instead of storage.objects ------------------------------------------------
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
  stored := private.uploaded(path, uid);
  if stored is null then raise exception 'invalid_media'; end if;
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
        select 1 from private.uploads o where o.path = thumb and o.user_id = uid and o.done
          and o.mime in ('image/jpeg', 'image/webp') and o.size < 512 * 1024) then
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

create or replace function private.check_preview(conversation uuid, uid uuid, message uuid, body text, preview jsonb) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  url text := preview ->> 'url';
  image text := nullif(preview ->> 'image_path', '');
begin
  if preview is null or jsonb_typeof(preview) <> 'object' then return null; end if;
  if url is null or url !~ '^https://' or char_length(url) > 2000 or position(url in coalesce(body, '')) = 0 then return null; end if;
  if image is not null and not (
      image = conversation || '/' || uid || '/' || message || '/preview'
      and exists (select 1 from private.uploads o where o.path = image and o.user_id = uid and o.done
        and o.mime in ('image/jpeg', 'image/webp') and o.size < 400 * 1024)) then
    image := null;
  end if;
  return jsonb_strip_nulls(jsonb_build_object(
    'url', url,
    'title', nullif(left(btrim(coalesce(preview ->> 'title', '')), 200), ''),
    'description', nullif(left(btrim(coalesce(preview ->> 'description', '')), 300), ''),
    'site', nullif(left(btrim(coalesce(preview ->> 'site', '')), 100), ''),
    'image_path', image));
end $$;

create or replace function private.check_encrypted_file(conversation uuid, uid uuid, message uuid, path text) returns text
language plpgsql stable security definer set search_path = '' as $$
begin
  if path is null then return null; end if;
  if private.media_conversation(path) is distinct from conversation
    or split_part(path, '/', 2) <> uid::text or split_part(path, '/', 3) <> message::text
    or not exists (select 1 from private.uploads o where o.path = check_encrypted_file.path and o.user_id = uid and o.done) then
    raise exception 'invalid_media';
  end if;
  return path;
end $$;

create or replace function private.open_once(message uuid) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if m.sender_id is not distinct from uid or m.deleted_at is not null or m.media ->> 'once' is distinct from 'true' then
    raise exception 'not_allowed';
  end if;
  perform private.check_can_reach(m.conversation_id, uid);
  change := private.next_change(m.conversation_id);
  -- Read again under the lock: two phones may open it at the same moment.
  select x.* into m from private.messages x where x.id = message for update;
  if m.media ->> 'path' is null then raise exception 'already_opened'; end if;
  perform private.queue_files(array[m.media ->> 'path']);
  update private.messages x set text = null, media = '{"once": true, "opened": true}'::jsonb, change_seq = change
    where x.id = message returning * into m;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;

-- Grants -----------------------------------------------------------------------------------------------------
revoke execute on function
  private.allow_upload(text, bigint, text), private.upload_done(text, bigint), private.uploaded(text, uuid),
  private.queue_files(text[]), private.retire_files(uuid), private.settle_files(uuid), private.note_media_recipient(),
  private.allow_download(text), private.media_received(text, int), private.expire_files(),
  private.files_to_remove(int), public.files_to_remove(int),
  public.allow_upload(text, bigint, text), public.upload_done(text, bigint), public.allow_download(text), public.media_received(text, int)
from public, anon, authenticated;
grant execute on function
  private.allow_upload(text, bigint, text), private.allow_download(text), private.media_received(text, int),
  public.allow_upload(text, bigint, text), public.allow_download(text), public.media_received(text, int)
to authenticated;
grant execute on function
  private.upload_done(text, bigint), public.upload_done(text, bigint),
  private.files_to_remove(int), public.files_to_remove(int)
to service_role;
