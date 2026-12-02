-- End-to-end encryption, step 2: an encrypted message may carry encrypted files. The server learns only where they
-- are (so access, view-once and cleanup keep working); what they are, and their keys, travel inside the message.

drop function public.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean);
drop function private.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean);

-- One file of an encrypted message: in the sender's folder for this message, and really uploaded.
create function private.check_encrypted_file(conversation uuid, uid uuid, message uuid, path text) returns text
language plpgsql stable security definer set search_path = '' as $$
begin
  if path is null then return null; end if;
  if private.media_conversation(path) is distinct from conversation
    or split_part(path, '/', 2) <> uid::text or split_part(path, '/', 3) <> message::text
    or not exists (select 1 from storage.objects o where o.bucket_id = 'chat-media' and o.name = path) then
    raise exception 'invalid_media';
  end if;
  return path;
end $$;

create function private.send_encrypted(message uuid, conversation uuid, device int, envelopes jsonb, reply_to uuid, is_forwarded boolean,
  files jsonb) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sent public.message_card;
  existing private.messages;
  wanted text[];
  given text[];
  stored jsonb;
  shown text;
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array' or jsonb_array_length(envelopes) not between 1 and 30 then
    raise exception 'invalid_message';
  end if;
  -- A retry of something already sent.
  select m.* into existing from private.messages m where m.id = message;
  if found then return private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded); end if;
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  select coalesce(array_agg(k order by k), '{}') into wanted from (
    select d.user_id::text || ':' || d.device_id::text k
    from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
    where m.conversation_id = conversation and not (d.user_id = uid and d.device_id = device)) s;
  select coalesce(array_agg(k order by k), '{}') into given from (
    select (e ->> 'user') || ':' || (e ->> 'device') k from jsonb_array_elements(envelopes) e) s;
  if not exists (select 1 from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
      where m.conversation_id = conversation and d.user_id <> uid) then
    raise exception 'no_keys';
  end if;
  if wanted <> given then raise exception 'devices_changed'; end if;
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

create function public.send_encrypted(message_id uuid, conversation_id uuid, device_id int, envelopes jsonb,
  reply_to_id uuid default null, forwarded boolean default false, files jsonb default null) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.send_encrypted($1, $2, $3, $4, $5, $6, $7) $$;

revoke execute on function private.check_encrypted_file(uuid, uuid, uuid, text),
  private.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean, jsonb), public.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean, jsonb)
  from public, anon, authenticated;
grant execute on function private.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean, jsonb),
  public.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean, jsonb) to authenticated;
