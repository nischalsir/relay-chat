-- Relay v48: encrypted messages that a phone could not open no longer wait forever.
--
-- 1. Device numbers are never handed out again. A phone that signed out and back in used to get the same number
--    (the lowest free one), so "ask the sending phone again" went to a new phone that never had the message, and the
--    app showed "your other phone" for itself. Each account now counts up (wrapping only after 127).
-- 2. Any of the sender's phones that was already set up when the message was sent may send it again (it got its
--    own copy then), not only the exact phone that sent it. The envelope remembers which phone answered, so the
--    receiving phone opens it with that phone's session.
-- 3. e2e_unanswerable tells a phone which of its waiting messages no phone can ever send again, so the app can
--    say so instead of "waiting".

-- 1. Device numbers -----------------------------------------------------------------------------------------------
create table if not exists private.e2e_device_counters (
  user_id uuid primary key references auth.users (id) on delete cascade,
  last_device int not null
);
alter table private.e2e_device_counters enable row level security;
revoke all on private.e2e_device_counters from public, anon, authenticated;

insert into private.e2e_device_counters (user_id, last_device)
  select d.user_id, max(d.device_id) from private.e2e_devices d group by d.user_id
  on conflict (user_id) do update set last_device = greatest(private.e2e_device_counters.last_device, excluded.last_device);

create or replace function private.e2e_register(registration int, identity text, signed_id int, signed_key text, signed_signature text,
  kyber_id int, kyber_key text, kyber_signature text) returns int
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  last int;
  n int;
begin
  perform private.check_rate(uid, 'e2e_register', 20, interval '1 day');
  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':e2e', 0));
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
      signed_prekey_signature, kyber_prekey_id, kyber_prekey, kyber_prekey_signature)
    values (uid, n, registration, identity, signed_id, signed_key, signed_signature, kyber_id, kyber_key, kyber_signature);
  insert into private.e2e_device_counters (user_id, last_device) values (uid, n)
    on conflict (user_id) do update set last_device = excluded.last_device;
  return n;
end $$;

-- 2. Any phone of the sender that had the message may send it again -------------------------------------------
alter table private.message_envelopes add column if not exists from_device int;

-- An envelope rewritten any other way (an edit) comes from the message's own sending phone again.
create or replace function private.envelope_from_sender() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.body is distinct from old.body and new.from_device is not distinct from old.from_device then
    new.from_device := null;
  end if;
  return new;
end $$;
drop trigger if exists envelope_from_sender on private.message_envelopes;
create trigger envelope_from_sender before update on private.message_envelopes
  for each row execute function private.envelope_from_sender();

-- Whether this phone of mine was set up by the time the message went out (so it got its own copy).
create or replace function private.e2e_had_message(uid uuid, device int, m private.messages) returns boolean
language sql stable security definer set search_path = '' as $$
  select m.sender_id = uid and exists (
    select 1 from private.e2e_devices d
    where d.user_id = uid and d.device_id = device and d.created_at <= m.sent_at)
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
    where m.sender_id = uid and m.deleted_at is null and m.sent_at >= since
      -- Not back to the phone that is asking.
      and not (r.user_id = uid and r.device_id = device)
    order by r.asked_at limit 200;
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
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body, from_device)
    values (message, to_user, to_device, kind, body, nullif(device, m.sender_device));
  delete from private.e2e_resend r where r.message_id = message and r.user_id = to_user and r.device_id = to_device;
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message;
  perform private.hint(m.conversation_id, 'message', change);
end $$;

-- sender_device is now the phone the envelope came from.
create or replace function private.e2e_envelopes(device int, messages uuid[]) returns table (
  message_id uuid, sender_id uuid, sender_device int, kind smallint, body text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query select e.message_id, m.sender_id, coalesce(e.from_device, m.sender_device), e.kind, e.body
    from private.message_envelopes e join private.messages m on m.id = e.message_id
    where e.user_id = uid and e.device_id = device and e.message_id = any (messages);
end $$;

-- 3. Messages no phone can send again ------------------------------------------------------------------------
-- Of the messages this phone asked for: those whose sender has no phone left that was set up when it was sent.
create or replace function private.e2e_unanswerable(device int, messages uuid[]) returns setof uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.require_device(uid, device);
  if cardinality(messages) > 500 then raise exception 'invalid_input'; end if;
  return query select r.message_id from private.e2e_resend r join private.messages m on m.id = r.message_id
    where r.user_id = uid and r.device_id = device and r.message_id = any (messages)
      and not exists (select 1 from private.message_envelopes e where e.message_id = m.id and e.user_id = uid and e.device_id = device and e.from_device is not null)
      and not exists (select 1 from private.e2e_devices d
        where d.user_id = m.sender_id and d.created_at <= m.sent_at and not (d.user_id = uid and d.device_id = device));
end $$;

create or replace function public.e2e_unanswerable(device_id int, message_ids uuid[]) returns setof uuid
language sql stable security invoker set search_path = '' as $$ select * from private.e2e_unanswerable($1, $2) $$;

revoke all on function private.e2e_had_message(uuid, int, private.messages) from public, anon, authenticated;
revoke all on function private.envelope_from_sender() from public, anon, authenticated;
revoke all on function private.e2e_unanswerable(int, uuid[]) from public, anon;
revoke all on function public.e2e_unanswerable(int, uuid[]) from public, anon;
grant execute on function private.e2e_unanswerable(int, uuid[]) to authenticated;
grant execute on function public.e2e_unanswerable(int, uuid[]) to authenticated;
