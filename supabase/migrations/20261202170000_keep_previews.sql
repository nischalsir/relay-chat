-- A delivered photo or video keeps its small preview picture on the server until the message is 30 days old or
-- unsent: the full file goes as soon as every phone has it, but a phone still needs the preview for the media
-- gallery and to forward the photo, and a phone added later can show it blurred with "Expired".

drop function private.retire_files(uuid);
create function private.retire_files(message uuid, keep_preview boolean default false) returns void
language plpgsql security definer set search_path = '' as $$
declare
  m private.messages;
  thumb text;
begin
  select x.* into m from private.messages x where x.id = message for update;
  if not found or m.files_gone_at is not null then return; end if;
  thumb := m.media ->> 'thumb_path';
  -- Only a preview in R2 is kept; an old one in Supabase goes with its file.
  if keep_preview and exists (select 1 from private.uploads u where u.path = thumb) then thumb := null; end if;
  perform private.queue_files(array[m.media ->> 'path', thumb, m.preview ->> 'image_path']);
  update private.messages x set files_gone_at = now() where x.id = message;
end $$;

create or replace function private.settle_files(message uuid) returns void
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
  perform private.retire_files(message, true);
end $$;

-- Gone: queued for removal, or the message's files have gone and this one is not a kept preview.
create or replace function private.allow_download(path text) returns text
language plpgsql stable security definer set search_path = '' as $$
begin
  perform private.require_user();
  if path is null or not coalesce(private.can_read_media(path), false) then raise exception 'not_found'; end if;
  if exists (select 1 from private.file_deletions d where d.path = allow_download.path)
    or (exists (select 1 from private.messages m
          where m.id = split_part(allow_download.path, '/', 3)::uuid and m.files_gone_at is not null)
        and not exists (select 1 from private.uploads u where u.path = allow_download.path)) then
    raise exception 'gone';
  end if;
  return case when exists (select 1 from private.uploads u where u.path = allow_download.path) then 'r2' else 'supabase' end;
end $$;

create or replace function private.expire_files() returns void
language plpgsql security definer set search_path = '' as $$
declare
  message uuid;
begin
  for message in select m.id from private.messages m
      where m.files_gone_at is null and m.deleted_at is null and m.sent_at < now() - interval '30 days'
        and (m.media ->> 'path' is not null or m.media ->> 'thumb_path' is not null or m.preview ->> 'image_path' is not null) loop
    perform private.retire_files(message);
  end loop;
  -- Previews kept after delivery. Driven from the uploads still in R2, which is small.
  perform private.queue_files(array[u.path]) from private.uploads u
    join private.messages m on m.id = split_part(u.path, '/', 3)::uuid
    where m.files_gone_at is not null and m.sent_at < now() - interval '30 days' and m.media ->> 'thumb_path' = u.path
      and not exists (select 1 from private.file_deletions d where d.path = u.path);
end $$;

-- Unsending takes the kept preview too.
create or replace function private.drop_unsent_media() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if old.media is not null then
    if old.files_gone_at is null then
      perform private.queue_files(array[old.media ->> 'path', old.media ->> 'thumb_path']);
    elsif exists (select 1 from private.uploads u where u.path = old.media ->> 'thumb_path') then
      perform private.queue_files(array[old.media ->> 'thumb_path']);
    end if;
    new.media := null;
  end if;
  return new;
end $$;

revoke execute on function private.retire_files(uuid, boolean) from public, anon, authenticated;
