-- Relay v69: phone numbers, so friends can find each other from their phone contacts.
--
-- What is kept: each person's own number (E.164, like +9779812345678) and a scrambled copy of it. The scrambled
-- copy is SHA-256 of 'relay-contacts-v1:' || number, written as hex. The phone works out the same scrambled copy
-- for every number in its contacts and sends only those, never the numbers themselves. The server answers with the
-- people whose scrambled copy matches and keeps nothing of what was sent.
--
-- Phone numbers have few digits, so a scrambled copy can still be guessed by someone who tries every number. That is
-- why matching is limited (5,000 numbers a request, 6 requests a day) and why people can turn off being found.
--
-- Not applied to the live database until NIS says yes.

-- Numbers --------------------------------------------------------------------------------------------------------------

create table if not exists private.phone_numbers (
  user_id uuid primary key references auth.users (id) on delete cascade,
  e164 text not null unique check (e164 ~ '^\+[1-9][0-9]{6,14}$'),
  hash text not null unique check (hash ~ '^[0-9a-f]{64}$'),
  country text check (country is null or country ~ '^[A-Z]{2}$'),
  discoverable boolean not null default true,
  added_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table private.phone_numbers enable row level security;
revoke all on private.phone_numbers from public, anon, authenticated;

-- Who was asked in their Relay chat to add a number, so nobody is asked twice.
create table if not exists private.phone_asks (
  user_id uuid primary key references auth.users (id) on delete cascade,
  message_id uuid,
  asked_at timestamptz not null default now()
);
alter table private.phone_asks enable row level security;
revoke all on private.phone_asks from public, anon, authenticated;

create or replace function private.phone_hash(e164 text) returns text
language sql immutable set search_path = '' as $$
  select encode(extensions.digest('relay-contacts-v1:' || e164, 'sha256'), 'hex')
$$;

-- '+977 981-234 5678' or '00977 9812345678' -> '+9779812345678'; anything else -> null.
create or replace function private.clean_phone(raw text) returns text
language sql immutable set search_path = '' as $$
  select case when x ~ '^\+[1-9][0-9]{6,14}$' then x end
  from (select regexp_replace(regexp_replace(trim(coalesce(raw, '')), '[\s().\-]', '', 'g'), '^00', '+') as x) s
$$;

-- Saves a number for someone. Used by set_my_phone and by a number typed into the Relay chat.
create or replace function private.save_phone(uid uuid, raw text, region text) returns text
language plpgsql security definer set search_path = '' as $$
declare
  number text := private.clean_phone(raw);
  digest text;
begin
  if number is null then raise exception 'invalid_phone'; end if;
  if region is not null and region !~ '^[A-Za-z]{2}$' then region := null; end if;
  digest := private.phone_hash(number);
  if exists (select 1 from private.phone_numbers p where p.hash = digest and p.user_id <> uid) then
    raise exception 'phone_taken';
  end if;
  insert into private.phone_numbers as p (user_id, e164, hash, country)
    values (uid, number, digest, upper(region))
    on conflict (user_id) do update set e164 = excluded.e164, hash = excluded.hash,
      country = coalesce(excluded.country, p.country), updated_at = now();
  return number;
end $$;

create or replace function private.set_my_phone(e164 text, country text default null) returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.check_rate(uid, 'set_phone', 10, interval '1 day');
  return private.save_phone(uid, e164, country);
end $$;

create or replace function private.my_phone()
returns table (e164 text, country text, discoverable boolean)
language sql stable security definer set search_path = '' as $$
  select p.e164, p.country, p.discoverable from private.phone_numbers p where p.user_id = private.require_user()
$$;

create or replace function private.clear_my_phone() returns void
language plpgsql security definer set search_path = '' as $$
begin
  delete from private.phone_numbers p where p.user_id = private.require_user();
end $$;

create or replace function private.set_phone_discoverable(visible boolean) returns void
language plpgsql security definer set search_path = '' as $$
begin
  update private.phone_numbers p set discoverable = visible, updated_at = now() where p.user_id = private.require_user();
  if not found then raise exception 'no_phone'; end if;
end $$;

-- Contacts ------------------------------------------------------------------------------------------------------------

-- The people among the phone's contacts. Takes scrambled numbers only, and keeps none of them.
create or replace function private.match_contacts(hashes text[])
returns table (hash text, user_id uuid, username text, display_name text, avatar_path text, state text)
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if hashes is null or cardinality(hashes) = 0 then return; end if;
  if cardinality(hashes) > 5000 then raise exception 'too_many'; end if;
  perform private.check_rate(uid, 'match_contacts', 6, interval '1 day');
  return query
    select n.hash, pr.id, pr.username, pr.display_name, pr.avatar_path,
      case
        when private.are_friends(uid, pr.id) then 'friend'
        when exists (select 1 from private.friend_requests r where r.sender_id = pr.id and r.recipient_id = uid) then 'incoming'
        when exists (select 1 from private.friend_requests r where r.sender_id = uid and r.recipient_id = pr.id) then 'outgoing'
        else null end
    from private.phone_numbers n
    join public.profiles pr on pr.id = n.user_id
    where n.hash = any (select lower(h) from unnest(hashes) h where h ~* '^[0-9a-f]{64}$')
      and n.discoverable
      and n.user_id <> uid
      and n.user_id <> private.relay_id()
      and pr.username is not null
      and not private.is_blocked_between(uid, n.user_id)
    limit 5000;
end $$;

-- Asking people in their Relay chat -------------------------------------------------------------------------------------

create or replace function private.phone_ask_words() returns text
language sql immutable set search_path = '' as $$
  select 'Add your phone number so friends who have it in their contacts can find you on Relay. '
      || 'Type it in the box below, or reply here with your number, starting with your country code. '
      || 'For example: +977 9812345678'
$$;

-- People with a finished profile and no number who were never asked.
create or replace function private.phone_ask_audience()
returns setof uuid
language sql stable security definer set search_path = '' as $$
  select u.id from auth.users u join public.profiles p on p.id = u.id
  where u.id <> private.relay_id() and u.email_confirmed_at is not null and p.username is not null
    and not exists (select 1 from private.phone_numbers n where n.user_id = u.id)
    and not exists (select 1 from private.phone_asks a where a.user_id = u.id)
$$;

-- For the Relay team: how many would be asked, and, with send = true, asks them. Each one gets a message in their Relay
-- chat, which also arrives as a notification.
create or replace function private.relay_admin_ask_phones(send boolean default false) returns integer
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin(true);
  target uuid;
  msg uuid;
  n int := 0;
begin
  if not send then
    return (select count(*) from private.phone_ask_audience());
  end if;
  for target in select t from private.phone_ask_audience() t loop
    msg := private.relay_say(target, private.phone_ask_words(), jsonb_build_object('k', 'phone_ask'));
    insert into private.phone_asks (user_id, message_id) values (target, msg) on conflict (user_id) do nothing;
    n := n + 1;
  end loop;
  perform private.relay_log(admin, 'phone_ask_sent', null, null, jsonb_build_object('count', n));
  return n;
end $$;

-- A number typed into the Relay chat. Returns true when the message was about a number and has been answered.
create or replace function private.relay_phone_reply(uid uuid, words text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  raw text := regexp_replace(trim(coalesce(words, '')), '[\s().\-]', '', 'g');
  saved text;
begin
  if raw !~ '^(\+|00)?[0-9]{6,15}$' then return false; end if;
  if raw !~ '^(\+|00)' then
    -- Digits with no country code: only worth an answer from someone Relay asked.
    if not exists (select 1 from private.phone_asks a where a.user_id = uid)
        or exists (select 1 from private.phone_numbers n where n.user_id = uid) then
      return false;
    end if;
    perform private.relay_say(uid,
      'Please send your number again starting with your country code, like +977 9812345678.',
      jsonb_build_object('k', 'phone_ask'));
    return true;
  end if;
  begin
    saved := private.save_phone(uid, raw, null);
  exception
    when others then
      perform private.relay_say(uid,
        case when sqlerrm = 'phone_taken'
          then 'That number is already on another Relay account, so I couldn''t add it here.'
          else 'That doesn''t look like a full phone number. Please send it starting with your country code, like +977 9812345678.' end,
        jsonb_build_object('k', case when sqlerrm = 'phone_taken' then 'system' else 'phone_ask' end));
      return true;
  end;
  perform private.relay_say(uid,
    'Saved ' || saved || '. Friends who have this number in their contacts can now find you on Relay. '
      || 'You can change it any time in Settings, Account.',
    jsonb_build_object('k', 'phone_saved'));
  return true;
end $$;

-- relay_on_message as it was, with numbers answered first.
create or replace function private.relay_on_message() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  thread private.relay_threads;
begin
  if new.sender_id = private.relay_id() or new.type not in ('text', 'image') or new.deleted_at is not null then return null; end if;
  select t.* into thread from private.relay_threads t where t.conversation_id = new.conversation_id;
  if thread.user_id is null or thread.user_id <> new.sender_id then return null; end if;
  update private.relay_threads t set last_user_message_at = new.sent_at, resolved_at = null where t.user_id = thread.user_id;
  update private.conversation_members m set last_delivered_seq = greatest(m.last_delivered_seq, new.seq),
      last_read_seq = greatest(m.last_read_seq, new.seq), shared_read_seq = greatest(m.shared_read_seq, new.seq)
    where m.conversation_id = new.conversation_id and m.user_id = private.relay_id();
  perform private.hint(new.conversation_id, 'receipt', 0);
  if new.type = 'text' and private.relay_phone_reply(thread.user_id, new.text) then
    return null;
  end if;
  if new.type = 'image' or thread.mode = 'admin' or not private.relay_feature('auto_replies') then
    update private.relay_threads t set needs_admin = true where t.user_id = thread.user_id;
    return null;
  end if;
  perform private.relay_answer(thread.user_id, new.text);
  return null;
end $$;

-- Public wrappers ---------------------------------------------------------------------------------------------------

create or replace function public.set_my_phone(e164 text, country text default null) returns text
language sql security invoker set search_path = '' as $$ select private.set_my_phone(e164, country) $$;

create or replace function public.my_phone() returns table (e164 text, country text, discoverable boolean)
language sql security invoker set search_path = '' as $$ select * from private.my_phone() $$;

create or replace function public.clear_my_phone() returns void
language sql security invoker set search_path = '' as $$ select private.clear_my_phone() $$;

create or replace function public.set_phone_discoverable(visible boolean) returns void
language sql security invoker set search_path = '' as $$ select private.set_phone_discoverable(visible) $$;

create or replace function public.match_contacts(hashes text[])
returns table (hash text, user_id uuid, username text, display_name text, avatar_path text, state text)
language sql security invoker set search_path = '' as $$ select * from private.match_contacts(hashes) $$;

create or replace function public.relay_admin_ask_phones(send boolean default false) returns integer
language sql security invoker set search_path = '' as $$ select private.relay_admin_ask_phones(send) $$;

do $$
declare f text;
begin
  foreach f in array array[
    'public.set_my_phone(text, text)', 'public.my_phone()', 'public.clear_my_phone()',
    'public.set_phone_discoverable(boolean)', 'public.match_contacts(text[])', 'public.relay_admin_ask_phones(boolean)',
    'private.set_my_phone(text, text)', 'private.my_phone()', 'private.clear_my_phone()',
    'private.set_phone_discoverable(boolean)', 'private.match_contacts(text[])', 'private.relay_admin_ask_phones(boolean)'
  ] loop
    execute format('revoke all on function %s from public, anon', f);
    execute format('grant execute on function %s to authenticated', f);
  end loop;
  foreach f in array array[
    'private.phone_hash(text)', 'private.clean_phone(text)', 'private.save_phone(uuid, text, text)',
    'private.phone_ask_words()', 'private.phone_ask_audience()', 'private.relay_phone_reply(uuid, text)'
  ] loop
    execute format('revoke all on function %s from public, anon, authenticated', f);
  end loop;
end $$;
