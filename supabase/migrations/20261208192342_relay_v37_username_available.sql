-- Live "is this username free?" check for the profile setup screen.
-- Reads profiles directly (not search_users), so a blocked person's name still counts as taken.
-- Your own current username counts as free for you. Rate limited so it can't be used to list every name.

create function private.username_available(wanted text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(wanted));
begin
  if clean is null or clean !~ '^[a-z0-9_]{3,20}$' then
    return false;
  end if;
  perform private.check_rate(uid, 'username_available', 300, interval '1 hour');
  return not exists (select 1 from public.profiles p where p.username = clean and p.id <> uid);
end $$;

create function public.username_available(username text) returns boolean
language sql security invoker set search_path = '' as $$ select private.username_available($1) $$;

revoke execute on function private.username_available(text) from public, anon, authenticated;
revoke execute on function public.username_available(text) from public, anon;
grant execute on function private.username_available(text), public.username_available(text) to authenticated;
