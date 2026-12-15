-- Relay v78: video messages. A short square video from the front camera is sent as an ordinary video marked
-- "round", which the app shows as a circle that plays in the chat. Only the mark is new: the file is checked as
-- every video is.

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
    'hd', case when kind <> 'file' and media ->> 'hd' = 'true' then true end,
    -- A video message: shown as a circle that plays in the chat.
    'round', case when kind = 'video' and media ->> 'round' = 'true' then true end));
end $$;
