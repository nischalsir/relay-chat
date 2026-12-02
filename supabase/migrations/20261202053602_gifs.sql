-- GIFs, stickers and memes found through KLIPY. Only the address is kept: each phone loads the picture from KLIPY.
alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call', 'notice', 'location', 'gif'));

create function private.check_gif(media jsonb) returns jsonb
language plpgsql immutable set search_path = '' as $$
declare
  kind text := media ->> 'kind';
  url text := media ->> 'url';
  still text := nullif(media ->> 'gif', '');
  w int;
  h int;
  pattern constant text := '^https://([a-z0-9-]+\.)*klipy\.com/[A-Za-z0-9/_.~%=&?+-]+$';
begin
  if media is null or jsonb_typeof(media) <> 'object' then raise exception 'invalid_media'; end if;
  begin
    w := (media ->> 'width')::int;
    h := (media ->> 'height')::int;
  exception when others then raise exception 'invalid_media';
  end;
  if kind is null or kind not in ('gif', 'sticker', 'meme') or url is null or url !~ pattern
    or (still is not null and still !~ pattern)
    or char_length(url) > 500 or char_length(coalesce(still, '')) > 500
    or w is null or h is null or w not between 1 and 4000 or h not between 1 and 4000
    or char_length(coalesce(media ->> 'slug', '')) > 200 or char_length(coalesce(media ->> 'title', '')) > 200 then
    raise exception 'invalid_media';
  end if;
  return jsonb_strip_nulls(jsonb_build_object('kind', kind, 'url', url, 'gif', still, 'width', w, 'height', h,
    'slug', nullif(btrim(media ->> 'slug'), ''), 'title', nullif(btrim(media ->> 'title'), '')));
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

  if kind is null or kind not in ('text', 'image', 'video', 'file', 'voice', 'location', 'gif') then raise exception 'invalid_message'; end if;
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
  if kind = 'location' then checked := private.check_location(media);
  elsif kind = 'gif' then checked := private.check_gif(media);
  elsif kind <> 'text' then checked := private.check_media(conversation, uid, message, kind, media); end if;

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
            when new.media ->> 'sticker' = 'true' then 'sticker'
            when new.type = 'gif' then coalesce(new.media ->> 'kind', 'gif') else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      -- A call announces itself.
      and new.type not in ('call', 'notice')
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      -- A request is announced once, without its words.
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;

create function private.send_gif(message uuid, conversation uuid, gif jsonb, reply_to uuid, is_forwarded boolean) returns public.message_card
language sql security definer set search_path = '' as $$
  select private.post_message(message, conversation, 'gif', null, gif, reply_to, is_forwarded)
$$;

create function public.send_gif(message_id uuid, conversation_id uuid, gif jsonb, reply_to_id uuid default null, forwarded boolean default false)
returns setof public.message_card language sql security invoker set search_path = '' as $$ select * from private.send_gif($1, $2, $3, $4, $5) $$;

revoke execute on function private.check_gif(jsonb), private.send_gif(uuid, uuid, jsonb, uuid, boolean),
  public.send_gif(uuid, uuid, jsonb, uuid, boolean) from public, anon, authenticated;
grant execute on function private.send_gif(uuid, uuid, jsonb, uuid, boolean), public.send_gif(uuid, uuid, jsonb, uuid, boolean) to authenticated;
