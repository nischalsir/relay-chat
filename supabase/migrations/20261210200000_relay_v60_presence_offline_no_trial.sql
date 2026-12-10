-- Relay v60
-- 1) Online is decided on the server: each heartbeat keeps a person online for 20 minutes, and signing out ends it
--    at once (before, a person who signed out still looked online until their last heartbeat ran out).
-- 2) The free month of Relay Verified is gone: nobody can claim it, now or after signing up.

alter table private.last_seen add column if not exists online_until timestamptz;

create or replace function private.touch_last_seen() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if (select s.share_last_seen from public.user_settings s where s.user_id = uid) then
    insert into private.last_seen (user_id, at, online_until) values (uid, now(), now() + interval '20 minutes')
      on conflict (user_id) do update set at = excluded.at, online_until = excluded.online_until;
  else
    delete from private.last_seen l where l.user_id = uid;
  end if;
end $$;

create or replace function private.go_offline() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.last_seen l set at = now(), online_until = now() where l.user_id = uid;
end $$;

create or replace function public.go_offline() returns void
language sql security invoker set search_path = '' as $$ select private.go_offline() $$;

-- What a friend sees: when the person was last here, and whether they still count as online.
create or replace function private.get_presence(target uuid) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.can_see_presence(uid, target) then return null; end if;
  return (
    select jsonb_build_object('at', l.at, 'online', coalesce(l.online_until > now(), false))
    from private.last_seen l where l.user_id = target
  );
end $$;

create or replace function public.get_presence(target uuid) returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.get_presence(target) $$;

revoke all on function private.go_offline() from public, anon;
revoke all on function public.go_offline() from public, anon;
revoke all on function private.get_presence(uuid) from public, anon;
revoke all on function public.get_presence(uuid) from public, anon;
grant execute on function private.go_offline() to authenticated;
grant execute on function public.go_offline() to authenticated;
grant execute on function private.get_presence(uuid) to authenticated;
grant execute on function public.get_presence(uuid) to authenticated;

-- No more free trial.
alter table public.profiles alter column verification_trial_used set default true;
-- The badge guard (private.relay_names) lets this through only with the official switch on, for this transaction.
select set_config('relay.badge', 'on', true);
update public.profiles set verification_trial_used = true where not verification_trial_used;

create or replace function private.relay_claim_trial() returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
  raise exception 'trial_unavailable';
end $$;
