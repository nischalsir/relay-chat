-- Relay v40: each person's app settings, saved to their account so a reinstall or a new phone gets them back.
-- One jsonb object per user, written and read only by that user through the two functions below.
-- The app never sends secrets here (no PINs, keys or hidden-chat codes), only choices like theme, sounds and folders.

create table if not exists private.user_settings (
  user_id uuid primary key references auth.users (id) on delete cascade,
  data jsonb not null,
  updated_at timestamptz not null default now()
);

alter table private.user_settings enable row level security;
revoke all on private.user_settings from public, anon, authenticated;

create or replace function private.save_my_settings(data jsonb) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if data is null or jsonb_typeof(data) <> 'object' then
    raise exception 'invalid_settings';
  end if;
  if octet_length(data::text) > 65536 then
    raise exception 'settings_too_large';
  end if;
  insert into private.user_settings (user_id, data, updated_at)
  values (uid, data, now())
  on conflict (user_id) do update set data = excluded.data, updated_at = now();
end $$;

create or replace function private.get_my_settings() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return (select s.data from private.user_settings s where s.user_id = uid);
end $$;

create or replace function public.save_my_settings(data jsonb) returns void
language sql security invoker set search_path = '' as $$ select private.save_my_settings(data) $$;

create or replace function public.get_my_settings() returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.get_my_settings() $$;

revoke all on function private.save_my_settings(jsonb) from public, anon;
revoke all on function private.get_my_settings() from public, anon;
revoke all on function public.save_my_settings(jsonb) from public, anon;
revoke all on function public.get_my_settings() from public, anon;
grant execute on function private.save_my_settings(jsonb) to authenticated;
grant execute on function private.get_my_settings() to authenticated;
grant execute on function public.save_my_settings(jsonb) to authenticated;
grant execute on function public.get_my_settings() to authenticated;
