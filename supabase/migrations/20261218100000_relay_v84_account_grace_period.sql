-- Account deletion waits 15 days. Deleting deactivates the account: its showable profile is held here and the
-- profile shows only the username; the account itself can do nothing but ask its status and reactivate with a
-- fresh emailed code. A daily job erases accounts whose 15 days are up (delete-account, purge mode).

create table private.deactivations (
  user_id uuid primary key references auth.users (id) on delete cascade,
  requested_at timestamptz not null default now(),
  purge_at timestamptz not null,
  held jsonb not null
);
alter table private.deactivations enable row level security;
revoke all on table private.deactivations from public, anon, authenticated;
create index deactivations_purge_at on private.deactivations (purge_at);

-- Signed in with a confirmed email: what require_user checked until now.
create or replace function private.signed_in_user() returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := (select auth.uid());
  confirmed timestamptz;
begin
  if uid is null then raise exception 'not_signed_in'; end if;
  select u.email_confirmed_at into confirmed from auth.users u where u.id = uid;
  if not found then raise exception 'not_signed_in'; end if;
  if confirmed is null then raise exception 'email_not_verified'; end if;
  return uid;
end $$;

create or replace function private.is_deactivated(uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.deactivations d where d.user_id = uid)
$$;

-- The one gate every user function passes: a deactivated account is refused everywhere.
create or replace function private.require_user() returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.signed_in_user();
begin
  if private.is_deactivated(uid) then raise exception 'account_deactivated'; end if;
  return uid;
end $$;

-- Each friend's phones refetch friends (names and photos).
create or replace function private.tell_all_friends(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  friend uuid;
begin
  for friend in
    select case when f.a = uid then f.b else f.a end from private.friends f where f.a = uid or f.b = uid
  loop
    perform realtime.send('{}'::jsonb, 'friends', 'user:' || friend, true);
  end loop;
end $$;

create or replace function private.deactivate(uid uuid) returns timestamptz
language plpgsql security definer set search_path = '' as $$
declare
  existing timestamptz;
  p public.profiles;
  until timestamptz := now() + interval '15 days';
begin
  if uid is null then raise exception 'invalid_user'; end if;
  select d.purge_at into existing from private.deactivations d where d.user_id = uid;
  if found then return existing; end if;
  select * into p from public.profiles where id = uid for update;
  if not found then raise exception 'invalid_user'; end if;

  insert into private.deactivations (user_id, purge_at, held) values (uid, until, jsonb_build_object(
    'display_name', p.display_name, 'bio', p.bio, 'avatar_path', p.avatar_path, 'cover_path', p.cover_path,
    'social_links', p.social_links, 'profile_song', p.profile_song, 'card_public', p.card_public,
    'name_style', p.name_style, 'verified_at', p.verified_at, 'verified_until', p.verified_until));

  perform set_config('relay.badge', 'on', true);
  update public.profiles set
    display_name = coalesce(p.username, ''), bio = '', avatar_path = null, cover_path = null,
    social_links = '[]'::jsonb, profile_song = null, card_public = false, name_style = null,
    verified_at = null, verified_until = null
  where id = uid;
  perform set_config('relay.badge', '', true);

  delete from private.devices where user_id = uid;
  perform private.tell_all_friends(uid);
  return until;
end $$;

create or replace function private.deactivation_status() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.signed_in_user();
  until timestamptz;
begin
  select d.purge_at into until from private.deactivations d where d.user_id = uid;
  return jsonb_build_object('deactivated', until is not null, 'purge_at', until);
end $$;

-- Needs an emailed code entered in the last 10 minutes, as deleting needs a fresh sign-in.
create or replace function private.reactivate() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.signed_in_user();
  h jsonb;
  fresh boolean;
begin
  select exists (
    select 1 from jsonb_array_elements(coalesce(auth.jwt() -> 'amr', '[]'::jsonb)) m
     where m ->> 'method' in ('otp', 'email')
       and (m ->> 'timestamp') ~ '^[0-9]+$'
       and extract(epoch from now()) - (m ->> 'timestamp')::bigint between 0 and 600
  ) into fresh;
  select d.held into h from private.deactivations d where d.user_id = uid for update;
  if not found then return; end if;
  if not fresh then raise exception 'requires_code'; end if;

  perform set_config('relay.badge', 'on', true);
  update public.profiles set
    display_name = coalesce(h ->> 'display_name', ''),
    bio = coalesce(h ->> 'bio', ''),
    avatar_path = h ->> 'avatar_path',
    cover_path = h ->> 'cover_path',
    social_links = coalesce(nullif(h -> 'social_links', 'null'::jsonb), '[]'::jsonb),
    profile_song = nullif(h -> 'profile_song', 'null'::jsonb),
    card_public = coalesce((h ->> 'card_public')::boolean, false),
    name_style = h ->> 'name_style',
    verified_at = (h ->> 'verified_at')::timestamptz,
    verified_until = (h ->> 'verified_until')::timestamptz
  where id = uid;
  perform set_config('relay.badge', '', true);

  delete from private.deactivations where user_id = uid;
  perform private.tell_all_friends(uid);
end $$;

create or replace function private.purge_due(batch int) returns setof uuid
language sql stable security definer set search_path = '' as $$
  select d.user_id from private.deactivations d
   where d.purge_at <= now()
   order by d.purge_at
   limit greatest(1, least(coalesce(batch, 50), 200))
$$;

-- The new-phone check runs during sign-in: it must work for a deactivated account, or the code screen and the
-- reactivation screen are never reached. Unchanged except for the gate it uses.
create or replace function public.device_check(device_secret text, device_name text default null) returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.signed_in_user();
  claims jsonb := auth.jwt();
  hash text;
  strong boolean;
  session_started timestamptz;
  cutoff timestamptz;
begin
  perform private.check_rate(uid, 'device_check', 60, interval '1 hour');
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
    -- Keep at most 25 trusted devices per user, evicting oldest last_seen first.
    delete from private.trusted_devices td
    where td.user_id = uid
      and td.device_hash in (
        select x.device_hash from private.trusted_devices x
        where x.user_id = uid
        order by x.last_seen desc
        offset 24
      );
    insert into private.trusted_devices (user_id, device_hash, name)
    values (uid, hash, left(device_name, 80))
    on conflict (user_id, device_hash) do update set last_seen = now();
    return 'trusted';
  end if;

  return 'needs_code';
end;
$$;

-- Public wrappers -------------------------------------------------------------------------------------
create or replace function public.deactivation_status() returns jsonb
language sql stable set search_path = '' as $$ select private.deactivation_status() $$;
create or replace function public.reactivate() returns void
language sql set search_path = '' as $$ select private.reactivate() $$;
-- For the delete-account function (service role) only.
create or replace function public.deactivate(uid uuid) returns timestamptz
language sql set search_path = '' as $$ select private.deactivate(uid) $$;
create or replace function public.purge_due(batch int) returns setof uuid
language sql stable set search_path = '' as $$ select * from private.purge_due(batch) $$;

-- Grants ----------------------------------------------------------------------------------------------
revoke all on function
  private.signed_in_user(), private.is_deactivated(uuid), private.tell_all_friends(uuid),
  private.deactivate(uuid), private.purge_due(int), private.deactivation_status(), private.reactivate(),
  public.deactivation_status(), public.reactivate(), public.deactivate(uuid), public.purge_due(int)
from public, anon, authenticated;
grant execute on function private.deactivation_status(), private.reactivate(),
  public.deactivation_status(), public.reactivate() to authenticated;
grant execute on function private.deactivate(uuid), private.purge_due(int),
  public.deactivate(uuid), public.purge_due(int) to service_role;
