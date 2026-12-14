-- relay_v74: the Worker's push finish no longer runs as the database owner from the public API.
--
-- public.worker_finish_push was SECURITY DEFINER so the Worker could call it with the publishable key, and Supabase's
-- checker flags every definer function anon can reach. It was never open: private.worker_finish_push refuses any call
-- without the Worker's signature (an HMAC with the vault key relay_worker_key), and that stays exactly as it is.
--
-- Now the public wrapper runs as the caller, like the other public wrappers. anon gets USAGE on the private schema
-- (it may not read or run anything there by default: no table grants, no function grants) and EXECUTE on this one
-- private function, which is the definer and still checks the signature. The private schema is not in the API, so
-- nothing new is reachable over REST. The Worker, the app and old app versions call nothing differently.

create or replace function public.worker_finish_push(push_id bigint, gone_fids text[], proof text) returns void
language sql security invoker set search_path = '' as $$ select private.worker_finish_push($1, $2, $3) $$;

grant usage on schema private to anon;
revoke execute on function private.worker_finish_push(bigint, text[], text) from public, authenticated;
grant execute on function private.worker_finish_push(bigint, text[], text) to anon, service_role;
-- Signed-in users have no reason to finish pushes.
revoke execute on function public.worker_finish_push(bigint, text[], text) from public, authenticated;
grant execute on function public.worker_finish_push(bigint, text[], text) to anon, service_role;

-- New functions are not runnable by anyone unless a migration grants it (default privileges, accounts migration),
-- so USAGE alone gives anon nothing else in private.

-- Constants with no fixed search_path (checker warning). They read nothing, so this changes no result.
alter function private.group_call_max() set search_path = '';
alter function private.group_call_stale() set search_path = '';
alter function private.group_call_ring() set search_path = '';
