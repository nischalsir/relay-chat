-- End-to-end encryption, step 1: each phone's public keys, one-time keys handed out once, and encrypted messages
-- delivered as one envelope per phone. The server never sees what is inside.

create table private.e2e_devices (
  user_id uuid not null references auth.users (id) on delete cascade,
  device_id int not null check (device_id between 1 and 127),
  registration_id int not null check (registration_id between 1 and 16380),
  identity_key text not null check (char_length(identity_key) between 40 and 100),
  signed_prekey_id int not null,
  signed_prekey text not null check (char_length(signed_prekey) between 40 and 100),
  signed_prekey_signature text not null check (char_length(signed_prekey_signature) between 80 and 120),
  kyber_prekey_id int not null,
  kyber_prekey text not null check (char_length(kyber_prekey) between 1000 and 3000),
  kyber_prekey_signature text not null check (char_length(kyber_prekey_signature) between 80 and 120),
  created_at timestamptz not null default now(),
  last_seen timestamptz not null default now(),
  primary key (user_id, device_id)
);
alter table private.e2e_devices enable row level security;

create table private.e2e_prekeys (
  user_id uuid not null,
  device_id int not null,
  kind text not null check (kind in ('ec', 'kyber')),
  key_id int not null,
  public_key text not null check (char_length(public_key) between 40 and 3000),
  signature text check (signature is null or char_length(signature) between 80 and 120),
  primary key (user_id, device_id, kind, key_id),
  foreign key (user_id, device_id) references private.e2e_devices (user_id, device_id) on delete cascade
);
alter table private.e2e_prekeys enable row level security;

alter table private.messages add column sender_device int;
alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call', 'notice', 'location', 'gif', 'encrypted'));
alter table private.messages drop constraint messages_media_check;
alter table private.messages add constraint messages_media_check check (
  type = 'encrypted'
  or (type in ('text', 'notice') and media is null)
  or (type not in ('text', 'notice') and (media is not null or deleted_at is not null)));

create table private.message_envelopes (
  message_id uuid not null references private.messages (id) on delete cascade,
  user_id uuid not null,
  device_id int not null,
  kind smallint not null check (kind in (2, 3)),
  body text not null check (char_length(body) between 1 and 100000),
  primary key (message_id, user_id, device_id),
  foreign key (user_id, device_id) references private.e2e_devices (user_id, device_id) on delete cascade
);
create index message_envelopes_device on private.message_envelopes (user_id, device_id);
alter table private.message_envelopes enable row level security;

create table private.e2e_resend (
  message_id uuid not null references private.messages (id) on delete cascade,
  user_id uuid not null,
  device_id int not null,
  asked_at timestamptz not null default now(),
  primary key (message_id, user_id, device_id),
  foreign key (user_id, device_id) references private.e2e_devices (user_id, device_id) on delete cascade
);
alter table private.e2e_resend enable row level security;

-- Unsent or expired messages leave nothing behind.
create function private.drop_envelopes() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.deleted_at is not null and old.deleted_at is null then
    delete from private.message_envelopes e where e.message_id = new.id;
    delete from private.e2e_resend r where r.message_id = new.id;
  end if;
  return null;
end $$;
create trigger drop_envelopes after update of deleted_at on private.messages
  for each row execute function private.drop_envelopes();

create function private.require_device(uid uuid, device int) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if device is null or not exists (select 1 from private.e2e_devices d where d.user_id = uid and d.device_id = device) then
    raise exception 'unknown_device';
  end if;
end $$;

-- Someone whose keys I may ask for: myself, or someone I share a chat with and have not blocked.
create function private.may_see_keys(uid uuid, other uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select uid = other or (
    not private.is_blocked_between(uid, other)
    and exists (select 1 from private.conversation_members a join private.conversation_members b on a.conversation_id = b.conversation_id
      where a.user_id = uid and b.user_id = other))
$$;

-- A new phone (an install). It gets the lowest free number; a person keeps at most 10, the least recently seen goes first.
create function private.e2e_register(registration int, identity text, signed_id int, signed_key text, signed_signature text,
  kyber_id int, kyber_key text, kyber_signature text) returns int
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  n int;
begin
  perform private.check_rate(uid, 'e2e_register', 20, interval '1 day');
  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':e2e', 0));
  while (select count(*) from private.e2e_devices d where d.user_id = uid) >= 10 loop
    delete from private.e2e_devices d where d.user_id = uid and d.device_id =
      (select x.device_id from private.e2e_devices x where x.user_id = uid order by x.last_seen limit 1);
  end loop;
  select min(g) into n from generate_series(1, 127) g
    where not exists (select 1 from private.e2e_devices d where d.user_id = uid and d.device_id = g);
  insert into private.e2e_devices (user_id, device_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
      signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature)
    values (uid, n, registration, identity, signed_id, signed_key, signed_signature, kyber_id, kyber_key, kyber_signature);
  return n;
end $$;

-- A newer signed key and last-resort Kyber key for one of my phones.
create function private.e2e_rotate(device int, signed_id int, signed_key text, signed_signature text,
  kyber_id int, kyber_key text, kyber_signature text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  perform private.check_rate(uid, 'e2e_rotate', 50, interval '1 day');
  update private.e2e_devices d set signed_prekey_id = signed_id, signed_prekey = signed_key, signed_prekey_signature = signed_signature,
      kyber_prekey_id = kyber_id, kyber_prekey = kyber_key, kyber_prekey_signature = kyber_signature, last_seen = now()
    where d.user_id = uid and d.device_id = device;
end $$;

create function private.e2e_upload(device int, ec jsonb, kyber jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  perform private.check_rate(uid, 'e2e_upload', 100, interval '1 day');
  if jsonb_array_length(coalesce(ec, '[]')) > 200 or jsonb_array_length(coalesce(kyber, '[]')) > 200 then raise exception 'invalid_input'; end if;
  insert into private.e2e_prekeys (user_id, device_id, kind, key_id, public_key)
    select uid, device, 'ec', (k ->> 'id')::int, k ->> 'key' from jsonb_array_elements(coalesce(ec, '[]')) k
    on conflict do nothing;
  insert into private.e2e_prekeys (user_id, device_id, kind, key_id, public_key, signature)
    select uid, device, 'kyber', (k ->> 'id')::int, k ->> 'key', k ->> 'signature' from jsonb_array_elements(coalesce(kyber, '[]')) k
    on conflict do nothing;
  if (select count(*) from private.e2e_prekeys p where p.user_id = uid and p.device_id = device) > 400 then raise exception 'invalid_input'; end if;
end $$;

-- How many one-time keys this phone has left, so it can top them up. Also says the phone is still in use.
create function private.e2e_counts(device int) returns table (ec int, kyber int)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  update private.e2e_devices d set last_seen = now() where d.user_id = uid and d.device_id = device and d.last_seen < now() - interval '1 hour';
  return query select count(*) filter (where p.kind = 'ec')::int, count(*) filter (where p.kind = 'kyber')::int
    from private.e2e_prekeys p where p.user_id = uid and p.device_id = device;
end $$;

-- A phone that signs out takes its keys with it.
create function private.e2e_forget(device int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  delete from private.e2e_devices d where d.user_id = uid and d.device_id = device;
end $$;

-- The phones of people I share chats with (and my own), with their identity keys.
create function private.e2e_devices_of(users uuid[]) returns table (user_id uuid, device_id int, registration_id int, identity_key text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if cardinality(users) > 50 then raise exception 'invalid_input'; end if;
  return query select d.user_id, d.device_id, d.registration_id, d.identity_key from private.e2e_devices d
    where d.user_id = any (users) and private.may_see_keys(uid, d.user_id)
    order by d.user_id, d.device_id;
end $$;

-- What is needed to start a session with each of someone's phones. Each one-time key is handed out once;
-- without them the last-resort Kyber key is used.
create function private.e2e_claim(target uuid, devices int[]) returns table (
  device_id int, registration_id int, identity_key text, signed_prekey_id int, signed_prekey text, signed_prekey_signature text,
  prekey_id int, prekey text, kyber_prekey_id int, kyber_prekey text, kyber_prekey_signature text)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  d private.e2e_devices;
  ec private.e2e_prekeys;
  ky private.e2e_prekeys;
begin
  if target is null or not private.may_see_keys(uid, target) then raise exception 'not_found'; end if;
  perform private.check_rate(uid, 'e2e_claim', 200, interval '1 hour');
  for d in select x.* from private.e2e_devices x where x.user_id = target and (devices is null or x.device_id = any (devices))
      order by x.device_id loop
    delete from private.e2e_prekeys p where (p.user_id, p.device_id, p.kind, p.key_id) =
      (select q.user_id, q.device_id, q.kind, q.key_id from private.e2e_prekeys q
        where q.user_id = target and q.device_id = d.device_id and q.kind = 'ec' order by q.key_id limit 1 for update skip locked)
      returning p.* into ec;
    delete from private.e2e_prekeys p where (p.user_id, p.device_id, p.kind, p.key_id) =
      (select q.user_id, q.device_id, q.kind, q.key_id from private.e2e_prekeys q
        where q.user_id = target and q.device_id = d.device_id and q.kind = 'kyber' order by q.key_id limit 1 for update skip locked)
      returning p.* into ky;
    device_id := d.device_id;
    registration_id := d.registration_id;
    identity_key := d.identity_key;
    signed_prekey_id := d.signed_prekey_id;
    signed_prekey := d.signed_prekey;
    signed_prekey_signature := d.signed_prekey_signature;
    prekey_id := ec.key_id;
    prekey := ec.public_key;
    kyber_prekey_id := coalesce(ky.key_id, d.kyber_prekey_id);
    kyber_prekey := coalesce(ky.public_key, d.kyber_prekey);
    kyber_prekey_signature := coalesce(ky.signature, d.kyber_prekey_signature);
    return next;
    ec := null;
    ky := null;
  end loop;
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

  if kind is null or kind not in ('text', 'image', 'video', 'file', 'voice', 'location', 'gif', 'encrypted') then raise exception 'invalid_message'; end if;
  if char_length(body) > 4000 or (kind = 'text' and char_length(btrim(coalesce(body, ''))) = 0) then
    raise exception 'invalid_text';
  end if;
  perform private.check_can_reach(conversation, uid);
  -- To someone who has not answered: a few words only.
  if not private.all_accepted(conversation) then
    if kind not in ('text', 'encrypted') then raise exception 'not_accepted'; end if;
    if (select count(*) from private.messages m where m.conversation_id = conversation and m.sender_id = uid) >= 5 then
      raise exception 'not_accepted';
    end if;
  end if;
  if reply_to is not null and not exists (
      select 1 from private.messages m where m.id = reply_to and m.conversation_id = conversation) then
    raise exception 'invalid_reply';
  end if;
  if kind = 'encrypted' then checked := null;
  elsif kind = 'location' then checked := private.check_location(media);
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

-- An encrypted message: one envelope for every phone in the chat except the sending one. If a phone was added or
-- removed meanwhile, nothing is sent and the sender's phone asks for the list again.
create function private.send_encrypted(message uuid, conversation uuid, device int, envelopes jsonb, reply_to uuid, is_forwarded boolean)
returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sent public.message_card;
  existing private.messages;
  wanted text[];
  given text[];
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
  sent := private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded);
  update private.messages x set sender_device = device where x.id = message;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e;
  return sent;
exception when invalid_text_representation or numeric_value_out_of_range then
  raise exception 'invalid_message';
end $$;

-- This phone's envelopes for the given messages.
create function private.e2e_envelopes(device int, messages uuid[]) returns table (
  message_id uuid, sender_id uuid, sender_device int, kind smallint, body text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query select e.message_id, m.sender_id, m.sender_device, e.kind, e.body
    from private.message_envelopes e join private.messages m on m.id = e.message_id
    where e.user_id = uid and e.device_id = device and e.message_id = any (messages);
end $$;

-- Read and stored on this phone: the envelope is no longer needed.
create function private.e2e_ack(device int, messages uuid[]) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  delete from private.message_envelopes e where e.user_id = uid and e.device_id = device and e.message_id = any (messages);
  delete from private.e2e_resend r where r.user_id = uid and r.device_id = device and r.message_id = any (messages);
end $$;

-- This phone could not open a message: ask the phone that sent it to send it again.
create function private.e2e_ask_again(device int, message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  perform private.require_device(uid, device);
  perform private.check_rate(uid, 'e2e_ask_again', 300, interval '1 hour');
  if m.type <> 'encrypted' or m.deleted_at is not null or m.sender_device is null then return; end if;
  insert into private.e2e_resend (message_id, user_id, device_id) values (message, uid, device) on conflict do nothing;
  perform private.hint(m.conversation_id, 'message', m.change_seq);
end $$;

-- What other phones asked this phone to send again.
create function private.e2e_asked(device int) returns table (message_id uuid, user_id uuid, device_id int)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  return query select r.message_id, r.user_id, r.device_id from private.e2e_resend r join private.messages m on m.id = r.message_id
    where m.sender_id = uid and m.sender_device = device and m.deleted_at is null order by r.asked_at limit 200;
end $$;

-- The sending phone answers: a fresh envelope for that phone. The message shows up again in that chat's changes.
create function private.e2e_send_again(device int, message uuid, to_user uuid, to_device int, kind smallint, body text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages;
  change bigint;
begin
  perform private.require_device(uid, device);
  select x.* into m from private.messages x where x.id = message;
  if not found or m.sender_id is distinct from uid or m.sender_device is distinct from device or m.deleted_at is not null then
    raise exception 'not_allowed';
  end if;
  if not exists (select 1 from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device) then
    raise exception 'not_allowed';
  end if;
  if kind not in (2, 3) or char_length(body) not between 1 and 100000 then raise exception 'invalid_message'; end if;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body) values (message, to_user, to_device, kind, body)
    on conflict (message_id, user_id, device_id) do update set kind = excluded.kind, body = excluded.body;
  delete from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device;
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message;
  perform private.hint(m.conversation_id, 'message', change);
end $$;

-- Phones unused for a month are dropped, so nobody keeps writing to them.
create function private.e2e_drop_stale() returns void
language sql security definer set search_path = '' as $$
  delete from private.e2e_devices d where d.last_seen < now() - interval '30 days'
$$;
select cron.schedule('e2e-drop-stale', '17 3 * * *', 'select private.e2e_drop_stale()');

create function public.e2e_register(registration_id int, identity_key text, signed_prekey_id int, signed_prekey text,
  signed_prekey_signature text, kyber_prekey_id int, kyber_prekey text, kyber_prekey_signature text) returns int
language sql security invoker set search_path = '' as $$ select private.e2e_register($1, $2, $3, $4, $5, $6, $7, $8) $$;
create function public.e2e_rotate(device_id int, signed_prekey_id int, signed_prekey text, signed_prekey_signature text,
  kyber_prekey_id int, kyber_prekey text, kyber_prekey_signature text) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_rotate($1, $2, $3, $4, $5, $6, $7) $$;
create function public.e2e_upload(device_id int, ec jsonb, kyber jsonb) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_upload($1, $2, $3) $$;
create function public.e2e_counts(device_id int) returns table (ec int, kyber int)
language sql security invoker set search_path = '' as $$ select * from private.e2e_counts($1) $$;
create function public.e2e_forget(device_id int) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_forget($1) $$;
create function public.e2e_devices_of(users uuid[]) returns table (user_id uuid, device_id int, registration_id int, identity_key text)
language sql security invoker set search_path = '' as $$ select * from private.e2e_devices_of($1) $$;
create function public.e2e_claim(target uuid, devices int[] default null) returns table (
  device_id int, registration_id int, identity_key text, signed_prekey_id int, signed_prekey text, signed_prekey_signature text,
  prekey_id int, prekey text, kyber_prekey_id int, kyber_prekey text, kyber_prekey_signature text)
language sql security invoker set search_path = '' as $$ select * from private.e2e_claim($1, $2) $$;
create function public.send_encrypted(message_id uuid, conversation_id uuid, device_id int, envelopes jsonb,
  reply_to_id uuid default null, forwarded boolean default false) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.send_encrypted($1, $2, $3, $4, $5, $6) $$;
create function public.e2e_envelopes(device_id int, message_ids uuid[]) returns table (
  message_id uuid, sender_id uuid, sender_device int, kind smallint, body text)
language sql security invoker set search_path = '' as $$ select * from private.e2e_envelopes($1, $2) $$;
create function public.e2e_ack(device_id int, message_ids uuid[]) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_ack($1, $2) $$;
create function public.e2e_ask_again(device_id int, message_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_ask_again($1, $2) $$;
create function public.e2e_asked(device_id int) returns table (message_id uuid, user_id uuid, device_id int)
language sql security invoker set search_path = '' as $$ select * from private.e2e_asked($1) $$;
create function public.e2e_send_again(device_id int, message_id uuid, to_user uuid, to_device int, kind smallint, body text) returns void
language sql security invoker set search_path = '' as $$ select private.e2e_send_again($1, $2, $3, $4, $5, $6) $$;

revoke execute on function
  private.drop_envelopes(), private.require_device(uuid, int), private.may_see_keys(uuid, uuid), private.e2e_drop_stale(),
  private.e2e_register(int, text, int, text, text, int, text, text), private.e2e_rotate(int, int, text, text, int, text, text),
  private.e2e_upload(int, jsonb, jsonb), private.e2e_counts(int), private.e2e_forget(int), private.e2e_devices_of(uuid[]),
  private.e2e_claim(uuid, int[]), private.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean), private.e2e_envelopes(int, uuid[]),
  private.e2e_ack(int, uuid[]), private.e2e_ask_again(int, uuid), private.e2e_asked(int),
  private.e2e_send_again(int, uuid, uuid, int, smallint, text),
  public.e2e_register(int, text, int, text, text, int, text, text), public.e2e_rotate(int, int, text, text, int, text, text),
  public.e2e_upload(int, jsonb, jsonb), public.e2e_counts(int), public.e2e_forget(int), public.e2e_devices_of(uuid[]),
  public.e2e_claim(uuid, int[]), public.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean), public.e2e_envelopes(int, uuid[]),
  public.e2e_ack(int, uuid[]), public.e2e_ask_again(int, uuid), public.e2e_asked(int),
  public.e2e_send_again(int, uuid, uuid, int, smallint, text)
from public, anon, authenticated;
grant execute on function
  private.e2e_register(int, text, int, text, text, int, text, text), private.e2e_rotate(int, int, text, text, int, text, text),
  private.e2e_upload(int, jsonb, jsonb), private.e2e_counts(int), private.e2e_forget(int), private.e2e_devices_of(uuid[]),
  private.e2e_claim(uuid, int[]), private.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean), private.e2e_envelopes(int, uuid[]),
  private.e2e_ack(int, uuid[]), private.e2e_ask_again(int, uuid), private.e2e_asked(int),
  private.e2e_send_again(int, uuid, uuid, int, smallint, text),
  public.e2e_register(int, text, int, text, text, int, text, text), public.e2e_rotate(int, int, text, text, int, text, text),
  public.e2e_upload(int, jsonb, jsonb), public.e2e_counts(int), public.e2e_forget(int), public.e2e_devices_of(uuid[]),
  public.e2e_claim(uuid, int[]), public.send_encrypted(uuid, uuid, int, jsonb, uuid, boolean), public.e2e_envelopes(int, uuid[]),
  public.e2e_ack(int, uuid[]), public.e2e_ask_again(int, uuid), public.e2e_asked(int),
  public.e2e_send_again(int, uuid, uuid, int, smallint, text)
to authenticated;
