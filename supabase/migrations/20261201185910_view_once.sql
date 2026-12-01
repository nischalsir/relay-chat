-- View once, and stickers.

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
    'once', case when kind in ('image', 'video') and media ->> 'once' = 'true' then true end,
    'hd', case when kind <> 'file' and media ->> 'hd' = 'true' then true end));
end $$;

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
          and not (m.media ->> 'once' = 'true' and m.sender_id = (select auth.uid()))
          and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name)))
$$;

create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker' else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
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

-- Opening is final: the file goes, and both people see that it was opened.
create function private.open_once(message uuid) returns public.message_card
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
  insert into private.file_deletions (path) values (m.media ->> 'path') on conflict do nothing;
  update private.messages x set text = null, media = '{"once": true, "opened": true}'::jsonb, change_seq = change
    where x.id = message returning * into m;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;
create function public.open_once(message_id uuid) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.open_once($1) $$;
revoke execute on function private.open_once(uuid), public.open_once(uuid) from public, anon, authenticated;
grant execute on function private.open_once(uuid), public.open_once(uuid) to authenticated;
