-- Relay v0.20 backend primitives:
-- 1) 24h Status Notes (friend-scoped)
-- 2) Close Friends list (for Stories)
-- 3) Active Devices Manager (list & revoke devices)
-- 4) Verified profile accent banner color
-- 5) In-app Referral tracking

create table if not exists private.status_notes (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  text text not null check (char_length(text) between 1 and 60),
  expires_at timestamptz not null default (now() + interval '24 hours'),
  updated_at timestamptz not null default now()
);
create index if not exists status_notes_expires_idx on private.status_notes (expires_at);

create table if not exists private.close_friends (
  user_id uuid not null references public.profiles(id) on delete cascade,
  friend_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (user_id, friend_id),
  check (user_id <> friend_id)
);

alter table public.profiles
  add column if not exists accent_color text;

create table if not exists private.referrals (
  referred_id uuid primary key references public.profiles(id) on delete cascade,
  referrer_id uuid not null references public.profiles(id) on delete cascade,
  created_at timestamptz not null default now(),
  check (referred_id <> referrer_id)
);
create index if not exists referrals_referrer_idx on private.referrals (referrer_id);

-- Status notes RPCs ------------------------------------------------------------------------

create or replace function private.set_status_note(note text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := btrim(coalesce(note, ''));
begin
  if clean = '' then
    delete from private.status_notes where user_id = uid;
    return;
  end if;
  if char_length(clean) > 60 then
    raise exception 'invalid_text';
  end if;
  perform private.check_rate(uid, 'status_note', 20, interval '1 hour');
  insert into private.status_notes (user_id, text, expires_at, updated_at)
  values (uid, clean, now() + interval '24 hours', now())
  on conflict (user_id) do update
    set text = excluded.text,
        expires_at = excluded.expires_at,
        updated_at = excluded.updated_at;
end $function$;

create or replace function public.set_status_note(note text)
returns void
language sql
set search_path to ''
as $function$ select private.set_status_note($1) $function$;

create or replace function private.get_status_notes()
returns table (user_id uuid, text text, expires_at timestamptz, updated_at timestamptz)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select n.user_id, n.text, n.expires_at, n.updated_at
    from private.status_notes n
    where n.expires_at > now()
      and (
        n.user_id = uid
        or (
          exists (
            select 1 from private.friends f
            where (f.a = uid and f.b = n.user_id) or (f.b = uid and f.a = n.user_id)
          )
          and not private.is_blocked_between(uid, n.user_id)
        )
      )
    order by (n.user_id = uid) desc, n.updated_at desc;
end $function$;

create or replace function public.get_status_notes()
returns table (user_id uuid, text text, expires_at timestamptz, updated_at timestamptz)
language sql
stable
set search_path to ''
as $function$ select * from private.get_status_notes() $function$;

-- Close friends RPCs -----------------------------------------------------------------------

create or replace function private.get_close_friends()
returns setof uuid
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select cf.friend_id
    from private.close_friends cf
    where cf.user_id = uid
    order by cf.created_at desc;
end $function$;

create or replace function public.get_close_friends()
returns setof uuid
language sql
stable
set search_path to ''
as $function$ select * from private.get_close_friends() $function$;

create or replace function private.set_close_friend(target uuid, is_close boolean)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if target is null or target = uid then raise exception 'invalid_user'; end if;
  if is_close then
    if not exists (
      select 1 from private.friends f
      where (f.a = uid and f.b = target) or (f.b = uid and f.a = target)
    ) then
      raise exception 'not_friends';
    end if;
    insert into private.close_friends (user_id, friend_id)
    values (uid, target)
    on conflict do nothing;
  else
    delete from private.close_friends where user_id = uid and friend_id = target;
  end if;
end $function$;

create or replace function public.set_close_friend(friend_id uuid, close boolean)
returns void
language sql
set search_path to ''
as $function$ select private.set_close_friend($1, $2) $function$;

-- Active devices manager RPCs --------------------------------------------------------------

create or replace function private.get_my_devices()
returns table (fid text, model text, app_version text, notifications_enabled boolean, updated_at timestamptz)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select d.fid, d.model, d.app_version, d.notifications_enabled, d.updated_at
    from private.devices d
    where d.user_id = uid
    order by d.updated_at desc;
end $function$;

create or replace function public.get_my_devices()
returns table (fid text, model text, app_version text, notifications_enabled boolean, updated_at timestamptz)
language sql
stable
set search_path to ''
as $function$ select * from private.get_my_devices() $function$;

create or replace function private.revoke_device(target_fid text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  delete from private.devices where user_id = uid and fid = target_fid;
end $function$;

create or replace function public.revoke_device(device_fid text)
returns void
language sql
set search_path to ''
as $function$ select private.revoke_device($1) $function$;

-- Verified profile accent perk -------------------------------------------------------------

create or replace function private.set_profile_accent(hex text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := nullif(btrim(coalesce(hex, '')), '');
  allowed boolean;
begin
  select (p.verified_at is not null or p.official) into allowed
  from public.profiles p where p.id = uid;
  if not coalesce(allowed, false) then
    raise exception 'not_allowed';
  end if;
  if clean is not null and clean !~ '^#[0-9A-Fa-f]{6}$' then
    raise exception 'invalid_text';
  end if;
  update public.profiles set accent_color = clean, updated_at = now() where id = uid;
end $function$;

create or replace function public.set_profile_accent(hex text)
returns void
language sql
set search_path to ''
as $function$ select private.set_profile_accent($1) $function$;

-- Referral tracking RPCs -------------------------------------------------------------------

create or replace function private.claim_referral(referrer_username text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(coalesce(referrer_username, '')));
  ref_uid uuid;
begin
  if clean = '' then raise exception 'invalid_username'; end if;
  select p.id into ref_uid from public.profiles p where p.username = clean;
  if ref_uid is null then raise exception 'not_found'; end if;
  if ref_uid = uid then raise exception 'not_allowed'; end if;
  insert into private.referrals (referred_id, referrer_id)
  values (uid, ref_uid)
  on conflict (referred_id) do nothing;
end $function$;

create or replace function public.claim_referral(referrer_username text)
returns void
language sql
set search_path to ''
as $function$ select private.claim_referral($1) $function$;

create or replace function private.get_referral_stats()
returns table (invited_count bigint, referred_by text)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select
      (select count(*) from private.referrals r where r.referrer_id = uid)::bigint as invited_count,
      (select p.username from private.referrals r join public.profiles p on p.id = r.referrer_id where r.referred_id = uid limit 1) as referred_by;
end $function$;

create or replace function public.get_referral_stats()
returns table (invited_count bigint, referred_by text)
language sql
stable
set search_path to ''
as $function$ select * from private.get_referral_stats() $function$;

grant execute on function public.set_status_note(text) to authenticated;
grant execute on function public.get_status_notes() to authenticated;
grant execute on function public.get_close_friends() to authenticated;
grant execute on function public.set_close_friend(uuid, boolean) to authenticated;
grant execute on function public.get_my_devices() to authenticated;
grant execute on function public.revoke_device(text) to authenticated;
grant execute on function public.set_profile_accent(text) to authenticated;
grant execute on function public.claim_referral(text) to authenticated;
grant execute on function public.get_referral_stats() to authenticated;
