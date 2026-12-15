-- Relay v75: lost encrypted messages can come back from the other people in the chat, and a phone that signs in
-- again replaces its own old encryption device instead of leaving it behind.
--
-- 1. One device per phone. e2e_register takes an install key (a hash the app makes from its own per-phone id). A
--    new registration from the same phone for the same account removes that phone's earlier devices, so a sign-out
--    that never reached the server (an expired session, no network) or a reinstall doesn't leave a dead device that
--    every message is still encrypted for, and that the server counts as able to send lost messages again.
-- 2. Any phone of someone still in the chat, set up before the message went out, may send it again, not only the
--    sender's own phones. The envelope records who answered, so the receiving phone opens it with that session.
-- 3. e2e_unanswerable counts those phones too.
-- 4. A one-time cleanup of devices already left behind this way.

-- 1. One device per phone -------------------------------------------------------------------------------------
alter table private.e2e_devices add column if not exists install text
  check (install is null or char_length(install) between 16 and 128);
create index if not exists e2e_devices_install on private.e2e_devices (user_id, install) where install is not null;

drop function if exists public.e2e_register(int, text, int, text, text, int, text, text);
drop function if exists private.e2e_register(int, text, int, text, text, int, text, text);

create or replace function private.e2e_register(registration int, identity text, signed_id int, signed_key text, signed_signature text,
  kyber_id int, kyber_key text, kyber_signature text, install text default null) returns int
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  last int;
  n int;
begin
  perform private.check_rate(uid, 'e2e_register', 20, interval '1 day');
  if install is not null and char_length(install) not between 16 and 128 then raise exception 'invalid_input'; end if;
  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':e2e', 0));
  -- This phone registering again: whatever it registered before is gone from it.
  if install is not null then
    delete from private.e2e_devices d where d.user_id = uid and d.install = e2e_register.install;
  end if;
  while (select count(*) from private.e2e_devices d where d.user_id = uid) >= 10 loop
    delete from private.e2e_devices d where d.user_id = uid and d.device_id =
      (select x.device_id from private.e2e_devices x where x.user_id = uid order by x.last_seen limit 1);
  end loop;
  select greatest(coalesce(c.last_device, 0), coalesce((select max(d.device_id) from private.e2e_devices d where d.user_id = uid), 0))
    into last from (select 1) one left join private.e2e_device_counters c on c.user_id = uid;
  -- The next number after every one used so far; after 127, the oldest free number comes round again.
  select min(g) into n from generate_series(last + 1, 127) g
    where not exists (select 1 from private.e2e_devices d where d.user_id = uid and d.device_id = g);
  if n is null then
    select min(g) into n from generate_series(1, 127) g
      where not exists (select 1 from private.e2e_devices d where d.user_id = uid and d.device_id = g);
  end if;
  insert into private.e2e_devices (user_id, device_id, registration_id, identity_key, signed_prekey_id, signed_prekey,
      signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature, install)
    values (uid, n, registration, identity, signed_id, signed_key, signed_signature, kyber_id, kyber_key, kyber_signature, e2e_register.install);
  insert into private.e2e_device_counters (user_id, last_device) values (uid, n)
    on conflict (user_id) do update set last_device = excluded.last_device;
  return n;
end $$;

create or replace function public.e2e_register(registration_id int, identity_key text, signed_prekey_id int, signed_prekey text,
  signed_prekey_signature text, kyber_prekey_id int, kyber_prekey text, kyber_prekey_signature text, install text default null) returns int
language sql set search_path = '' as $$ select private.e2e_register($1, $2, $3, $4, $5, $6, $7, $8, $9) $$;

revoke all on function private.e2e_register(int, text, int, text, text, int, text, text, text) from public, anon, authenticated;
revoke all on function public.e2e_register(int, text, int, text, text, int, text, text, text) from public, anon;
grant execute on function public.e2e_register(int, text, int, text, text, int, text, text, text) to authenticated;

-- 2. Anyone in the chat who had the message may send it again ----------------------------------------------------
alter table private.message_envelopes add column if not exists from_user uuid;

-- An envelope rewritten any other way (an edit) comes from the message's own sending phone again.
create or replace function private.envelope_from_sender() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.body is distinct from old.body and new.from_device is not distinct from old.from_device
     and new.from_user is not distinct from old.from_user then
    new.from_device := null;
    new.from_user := null;
  end if;
  return new;
end $$;

-- Whether this phone was set up by the time the message went out (so it got its own copy): one of the sender's
-- phones, or a phone of someone who was in the chat then and still is.
create or replace function private.e2e_had_message(uid uuid, device int, m private.messages) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
      select 1 from private.e2e_devices d
      where d.user_id = uid and d.device_id = device and d.created_at <= m.sent_at)
    and (m.sender_id = uid or exists (
      select 1 from private.conversation_members c
      where c.conversation_id = m.conversation_id and c.user_id = uid and c.joined_at <= m.sent_at and c.left_seq is null))
$$;

create or replace function private.e2e_asked(device int) returns table (message_id uuid, user_id uuid, device_id int)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  since timestamptz;
begin
  perform private.require_device(uid, device);
  select d.created_at into since from private.e2e_devices d where d.user_id = uid and d.device_id = device;
  return query select r.message_id, r.user_id, r.device_id from private.e2e_resend r join private.messages m on m.id = r.message_id
    where m.deleted_at is null and m.sent_at >= since
      and (m.sender_id = uid or exists (
        select 1 from private.conversation_members c
        where c.conversation_id = m.conversation_id and c.user_id = uid and c.joined_at <= m.sent_at and c.left_seq is null))
      -- Not back to the phone that is asking.
      and not (r.user_id = uid and r.device_id = device)
    -- The sender's own phones first; the others answer what is still waiting.
    order by (m.sender_id = uid) desc, r.asked_at limit 200;
end $$;

create or replace function private.e2e_send_again(device int, message uuid, to_user uuid, to_device int, kind smallint, body text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages;
  change bigint;
begin
  perform private.require_device(uid, device);
  select x.* into m from private.messages x where x.id = message;
  if not found or m.deleted_at is not null or not private.e2e_had_message(uid, device, m) then
    raise exception 'not_allowed';
  end if;
  if not exists (select 1 from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device) then
    raise exception 'not_allowed';
  end if;
  if kind not in (2, 3) or char_length(body) not between 1 and 100000 then raise exception 'invalid_message'; end if;
  -- A fresh row, so the phone that answered is the one it is opened with.
  delete from private.message_envelopes e where e.message_id = message and e.user_id = to_user and e.device_id = to_device;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body, from_device, from_user)
    values (message, to_user, to_device, kind, body,
      case when uid = m.sender_id then nullif(device, m.sender_device) else device end,
      case when uid = m.sender_id then null else uid end);
  delete from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device;
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message;
  perform private.hint(m.conversation_id, 'message', change);
end $$;

-- sender_id and sender_device are whoever's phone the envelope came from.
create or replace function private.e2e_envelopes(device int, messages uuid[]) returns table (
  message_id uuid, sender_id uuid, sender_device int, kind smallint, body text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query select e.message_id, coalesce(e.from_user, m.sender_id), coalesce(e.from_device, m.sender_device), e.kind, e.body
    from private.message_envelopes e join private.messages m on m.id = e.message_id
    where e.user_id = uid and e.device_id = device and e.message_id = any (messages);
end $$;

-- 3. Messages no phone can send again ------------------------------------------------------------------------
create or replace function private.e2e_unanswerable(device int, messages uuid[]) returns setof uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query select r.message_id from private.e2e_resend r join private.messages m on m.id = r.message_id
    where r.user_id = uid and r.device_id = device and r.message_id = any (messages)
      and not exists (select 1 from private.message_envelopes e where e.message_id = m.id and e.user_id = uid and e.device_id = device
        and (e.from_device is not null or e.from_user is not null))
      and not exists (select 1 from private.e2e_devices d
        where d.created_at <= m.sent_at and not (d.user_id = uid and d.device_id = device)
          and (d.user_id = m.sender_id or exists (
            select 1 from private.conversation_members c
            where c.conversation_id = m.conversation_id and c.user_id = d.user_id and c.joined_at <= m.sent_at and c.left_seq is null)));
end $$;

-- 4. Devices already left behind --------------------------------------------------------------------------------
-- Phones that signed out or were reinstalled before this, and have not been heard from since: each has a newer
-- device on the same account that has been seen after it, and none of them has checked in for two days.
delete from private.e2e_devices d
where d.last_seen < now() - interval '2 days'
  and exists (select 1 from private.e2e_devices x
    where x.user_id = d.user_id and x.created_at > d.last_seen and x.last_seen > now() - interval '2 days');
