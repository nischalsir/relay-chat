-- Accounts: profiles, settings, blocks, reports, search, avatars.
-- Tables are read under RLS. All writes go through public functions that call private definer functions.

create schema private;
revoke all on schema private from public;
grant usage on schema private to authenticated;

-- Functions are callable by everyone unless this default is removed.
alter default privileges revoke execute on functions from public;
alter default privileges in schema public revoke execute on functions from anon, authenticated;
alter default privileges in schema public revoke all on tables from anon, authenticated;

-- Tables -------------------------------------------------------------------------------------------
create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  username text unique check (username ~ '^[a-z0-9_]{3,20}$'),
  display_name text not null default '' check (char_length(display_name) <= 50),
  bio text not null default '' check (char_length(bio) <= 160),
  avatar_path text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
-- Prefix search.
create index profiles_username_prefix on public.profiles (username text_pattern_ops);

create table public.user_settings (
  user_id uuid primary key references auth.users (id) on delete cascade,
  notify_messages boolean not null default true,
  notify_calls boolean not null default true,
  show_preview boolean not null default true,
  share_last_seen boolean not null default true,
  share_read_receipts boolean not null default true
);

create table public.blocks (
  blocker_id uuid not null references auth.users (id) on delete cascade,
  blocked_id uuid not null references auth.users (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);
create index blocks_blocked on public.blocks (blocked_id);

create table private.reports (
  id bigint generated always as identity primary key,
  reporter_id uuid references auth.users (id) on delete set null,
  reported_id uuid references auth.users (id) on delete cascade,
  reason text not null check (char_length(reason) between 1 and 1000),
  created_at timestamptz not null default now()
);
create index reports_reporter on private.reports (reporter_id);
create index reports_reported on private.reports (reported_id);

create table private.rate_events (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users (id) on delete cascade,
  action text not null,
  at timestamptz not null default now()
);
create index rate_events_lookup on private.rate_events (user_id, action, at);

alter table public.profiles enable row level security;
alter table public.user_settings enable row level security;
alter table public.blocks enable row level security;
alter table private.reports enable row level security;
alter table private.rate_events enable row level security;

revoke all on public.profiles, public.user_settings, public.blocks from anon, authenticated;
grant select on public.profiles, public.user_settings, public.blocks to authenticated;

create policy "own profile" on public.profiles for select to authenticated
  using ((select auth.uid()) = id);
create policy "own settings" on public.user_settings for select to authenticated
  using ((select auth.uid()) = user_id);
create policy "own blocks" on public.blocks for select to authenticated
  using ((select auth.uid()) = blocker_id);

-- Helpers ------------------------------------------------------------------------------------------
create function private.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id) values (new.id);
  insert into public.user_settings (user_id) values (new.id);
  return new;
end $$;

create trigger on_auth_user_created after insert on auth.users
  for each row execute function private.handle_new_user();

-- The signed-in user with a confirmed email, or an error.
create function private.require_user() returns uuid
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

create function private.is_blocked_between(a uuid, b uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.blocks
    where (blocker_id = a and blocked_id = b) or (blocker_id = b and blocked_id = a))
$$;

create function private.check_rate(uid uuid, what text, max_count int, span interval) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':' || what, 0));
  if (select count(*) from private.rate_events r
      where r.user_id = uid and r.action = what and r.at > clock_timestamp() - span) >= max_count then
    raise exception 'rate_limited';
  end if;
  insert into private.rate_events (user_id, action, at) values (uid, what, clock_timestamp());
end $$;

-- Profile ------------------------------------------------------------------------------------------
create function private.claim_username(wanted text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(wanted);
begin
  if clean is null or clean !~ '^[a-z0-9_]{3,20}$' then raise exception 'invalid_username'; end if;
  perform private.check_rate(uid, 'claim_username', 5, interval '1 day');
  update public.profiles p
    set username = clean,
        display_name = case when p.display_name = '' then clean else p.display_name end,
        updated_at = now()
    where p.id = uid;
exception when unique_violation then
  raise exception 'username_taken';
end $$;

create function private.update_profile(new_display_name text, new_bio text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := btrim(new_display_name);
begin
  if clean is null or char_length(clean) not between 1 and 50 then raise exception 'invalid_display_name'; end if;
  if new_bio is null or char_length(new_bio) > 160 then raise exception 'invalid_bio'; end if;
  update public.profiles set display_name = clean, bio = new_bio, updated_at = now() where id = uid;
end $$;

create function private.set_avatar(new_path text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if new_path is not null and (
      new_path !~ ('^' || uid::text || '/[A-Za-z0-9-]+\.webp$')
      or not exists (select 1 from storage.objects o where o.bucket_id = 'avatars' and o.name = new_path)) then
    raise exception 'invalid_path';
  end if;
  update public.profiles set avatar_path = new_path, updated_at = now() where id = uid;
end $$;

create type public.profile_card as (id uuid, username text, display_name text, bio text, avatar_path text);

create function private.get_profile(target uuid) returns setof public.profile_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path from public.profiles p
    where p.id = target and p.username is not null
      and (p.id = uid or not private.is_blocked_between(uid, p.id));
end $$;

create function private.search_users(prefix text) returns setof public.profile_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(prefix));
begin
  if clean is null or char_length(clean) not between 3 and 20 then raise exception 'invalid_prefix'; end if;
  perform private.check_rate(uid, 'search_users', 30, interval '1 minute');
  -- Usernames hold only a-z, 0-9 and _, so any other character cannot match.
  if clean !~ '^[a-z0-9_]+$' then return; end if;
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path from public.profiles p
    where p.username like replace(clean, '_', '\_') || '%'
      and p.id <> uid and not private.is_blocked_between(uid, p.id)
    order by p.username limit 20;
end $$;

-- Safety -------------------------------------------------------------------------------------------
create function private.block_user(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if target is null or target = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = target) then raise exception 'not_found'; end if;
  insert into public.blocks (blocker_id, blocked_id) values (uid, target) on conflict do nothing;
end $$;

create function private.unblock_user(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  delete from public.blocks where blocker_id = uid and blocked_id = target;
end $$;

create function private.get_blocked() returns setof public.profile_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, ''::text, null::text
    from public.blocks b join public.profiles p on p.id = b.blocked_id
    where b.blocker_id = uid order by b.created_at desc;
end $$;

create function private.report_user(target uuid, why text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if why is null or char_length(btrim(why)) not between 1 and 1000 then raise exception 'invalid_reason'; end if;
  if target = uid or not exists (select 1 from public.profiles p where p.id = target) then
    raise exception 'not_found';
  end if;
  perform private.check_rate(uid, 'report_user', 20, interval '1 day');
  insert into private.reports (reporter_id, reported_id, reason) values (uid, target, btrim(why));
end $$;

create function private.update_settings(messages boolean, calls boolean, preview boolean, last_seen boolean, receipts boolean)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if num_nulls(messages, calls, preview, last_seen, receipts) > 0 then raise exception 'invalid_settings'; end if;
  update public.user_settings
    set notify_messages = messages, notify_calls = calls, show_preview = preview,
        share_last_seen = last_seen, share_read_receipts = receipts
    where user_id = uid;
end $$;

-- What the app calls -------------------------------------------------------------------------------
create function public.claim_username(username text) returns void
language sql security invoker set search_path = '' as $$ select private.claim_username($1) $$;
create function public.update_profile(display_name text, bio text) returns void
language sql security invoker set search_path = '' as $$ select private.update_profile($1, $2) $$;
create function public.set_avatar(path text) returns void
language sql security invoker set search_path = '' as $$ select private.set_avatar($1) $$;
create function public.get_profile(user_id uuid) returns setof public.profile_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_profile($1) $$;
create function public.search_users(prefix text) returns setof public.profile_card
language sql security invoker set search_path = '' as $$ select * from private.search_users($1) $$;
create function public.block_user(user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.block_user($1) $$;
create function public.unblock_user(user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.unblock_user($1) $$;
create function public.get_blocked() returns setof public.profile_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_blocked() $$;
create function public.report_user(user_id uuid, reason text) returns void
language sql security invoker set search_path = '' as $$ select private.report_user($1, $2) $$;
create function public.update_settings(
  notify_messages boolean, notify_calls boolean, show_preview boolean, share_last_seen boolean, share_read_receipts boolean)
returns void language sql security invoker set search_path = '' as $$ select private.update_settings($1, $2, $3, $4, $5) $$;

revoke execute on all functions in schema private from public, anon, authenticated;
revoke execute on all functions in schema public from public, anon, authenticated;
grant execute on function
  private.claim_username(text), private.update_profile(text, text), private.set_avatar(text),
  private.get_profile(uuid), private.search_users(text), private.block_user(uuid), private.unblock_user(uuid),
  private.get_blocked(), private.report_user(uuid, text),
  private.update_settings(boolean, boolean, boolean, boolean, boolean),
  public.claim_username(text), public.update_profile(text, text), public.set_avatar(text),
  public.get_profile(uuid), public.search_users(text), public.block_user(uuid), public.unblock_user(uuid),
  public.get_blocked(), public.report_user(uuid, text),
  public.update_settings(boolean, boolean, boolean, boolean, boolean)
to authenticated;

-- Avatars ------------------------------------------------------------------------------------------
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('avatars', 'avatars', false, 5 * 1024 * 1024, array['image/webp']);

-- The caller's own files, or the current photo of someone with no block either way.
create function private.can_read_avatar(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select split_part(object_name, '/', 1) = (select auth.uid())::text
    or exists (
      select 1 from public.profiles p
      where p.avatar_path = object_name and p.username is not null
        and not private.is_blocked_between((select auth.uid()), p.id))
$$;
revoke execute on function private.can_read_avatar(text) from public, anon;
grant execute on function private.can_read_avatar(text) to authenticated;

create policy "read avatars" on storage.objects for select to authenticated
  using (bucket_id = 'avatars' and private.can_read_avatar(name));
create policy "add own avatar" on storage.objects for insert to authenticated
  with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = (select auth.uid())::text);
