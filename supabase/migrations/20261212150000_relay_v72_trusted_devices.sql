-- Relay 2.5.3: a sign-in code for new phones.
-- Each phone keeps a random secret; only its SHA-256 is stored here. A password sign-in on a phone the account
-- has not trusted yet gets "needs_code", and the app asks for the code emailed to the account before signing in.

create table if not exists private.trusted_devices (
  user_id uuid not null references auth.users (id) on delete cascade,
  device_hash text not null,
  name text,
  created_at timestamptz not null default now(),
  last_seen timestamptz not null default now(),
  primary key (user_id, device_hash)
);
alter table private.trusted_devices enable row level security;

-- When the check started. Sessions from before this keep working and trust their phone the first time it asks,
-- so nobody already signed in is locked out by the update.
create table if not exists private.device_check_settings (
  id boolean primary key default true check (id),
  since timestamptz not null default now()
);
alter table private.device_check_settings enable row level security;
insert into private.device_check_settings (id) values (true) on conflict (id) do nothing;

create or replace function public.device_check(device_secret text, device_name text default null)
returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  claims jsonb := auth.jwt();
  hash text;
  strong boolean;
  session_started timestamptz;
  cutoff timestamptz;
begin
  if device_secret is null or length(device_secret) < 32 then
    raise exception 'bad_device' using errcode = '22023';
  end if;
  hash := encode(sha256(convert_to(device_secret, 'UTF8')), 'hex');

  update private.trusted_devices
     set last_seen = now(), name = coalesce(left(device_name, 80), name)
   where user_id = uid and device_hash = hash;
  if found then
    return 'trusted';
  end if;

  -- Signed in with an emailed code (sign-in, sign-up or reset) or a passkey: this phone is now trusted.
  select exists (
    select 1 from jsonb_array_elements(coalesce(claims -> 'amr', '[]'::jsonb)) m
     where m ->> 'method' in ('otp', 'magiclink', 'email/signup', 'recovery', 'webauthn', 'passkey', 'mfa/webauthn')
  ) into strong;

  if not strong then
    select s.created_at into session_started
      from auth.sessions s
     where s.id = nullif(claims ->> 'session_id', '')::uuid and s.user_id = uid;
    select d.since into cutoff from private.device_check_settings d where d.id;
    strong := session_started is not null and cutoff is not null and session_started < cutoff;
  end if;

  if strong then
    insert into private.trusted_devices (user_id, device_hash, name)
    values (uid, hash, left(device_name, 80))
    on conflict (user_id, device_hash) do update set last_seen = now();
    return 'trusted';
  end if;

  return 'needs_code';
end;
$$;

revoke all on function public.device_check(text, text) from public, anon;
grant execute on function public.device_check(text, text) to authenticated;
