-- Relay v61: phones now say they are still here every minute while they have internet, so someone whose internet
-- goes off shows offline after 2 minutes instead of 20.
create or replace function private.touch_last_seen() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if (select s.share_last_seen from public.user_settings s where s.user_id = uid) then
    insert into private.last_seen (user_id, at, online_until) values (uid, now(), now() + interval '2 minutes')
      on conflict (user_id) do update set at = excluded.at, online_until = excluded.online_until;
  else
    delete from private.last_seen l where l.user_id = uid;
  end if;
end $$;

-- Anyone already marked online for longer than that comes down to the new window.
update private.last_seen set online_until = least(online_until, at + interval '2 minutes') where online_until is not null;
