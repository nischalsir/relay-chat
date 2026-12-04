-- Messages can be edited for 15 minutes after sending (was 24 hours), for everyone.

create or replace function private.edit_message(message uuid, body text)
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
  if body is null or char_length(btrim(body)) = 0 or char_length(body) > 4000 then raise exception 'invalid_text'; end if;
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  change := private.next_change(m.conversation_id);
  -- Checked after the lock, so an unsend cannot slip in between.
  update private.messages x set text = btrim(body), edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'text' and x.sent_at > now() - interval '15 minutes'
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

create or replace function private.edit_encrypted(message uuid, device integer, envelopes jsonb)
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
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_envelopes(m.conversation_id, uid, device, envelopes);
  change := private.next_change(m.conversation_id);
  update private.messages x set edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'encrypted' and x.sent_at > now() - interval '15 minutes'
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e
    on conflict (message_id, user_id, device_id) do update set kind = excluded.kind, body = excluded.body;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;
