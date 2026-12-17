-- Once a day, ask the purge-deactivated function to erase accounts whose 15 days are up. Same address and secret
-- as the storage cleanup (vault: cleanup_url, push_hook_secret); only the function name differs.
create or replace function private.poke_purge() returns void
language plpgsql security definer set search_path = '' as $$
declare
  cleanup text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'cleanup_url');
  secret text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_hook_secret');
  url text := regexp_replace(cleanup, '/storage-cleanup/?$', '/purge-deactivated');
begin
  if cleanup is null or secret is null or url = cleanup then return; end if;
  perform net.http_post(url := url, body := '{}'::jsonb,
    headers := jsonb_build_object('content-type', 'application/json', 'x-hook-secret', secret));
end $$;
revoke all on function private.poke_purge() from public, anon, authenticated;

select cron.schedule('purge-deactivated', '27 3 * * *', $$ select private.poke_purge() $$);
