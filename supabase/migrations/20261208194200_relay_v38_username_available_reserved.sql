-- Reserved names (admin, support, names that look official...) are refused by the relay_names trigger with
-- username_taken, so the live check must call them taken too.
create or replace function private.username_available(wanted text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  clean text := lower(btrim(wanted));
begin
  if clean is null or clean !~ '^[a-z0-9_]{3,20}$' or private.reserved_username(clean) then
    return false;
  end if;
  perform private.check_rate(uid, 'username_available', 300, interval '1 hour');
  return not exists (select 1 from public.profiles p where p.username = clean and p.id <> uid);
end $$;
