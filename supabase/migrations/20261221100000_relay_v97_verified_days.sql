-- Relay v97: gives someone days of Relay Verified (ads watched, a friend invited). Days add up.
create function private.grant_verified_days(p_user uuid, p_days int, p_reason text) returns timestamptz
language plpgsql security definer set search_path = '' as $$
declare
  prof public.profiles;
  until_ts timestamptz;
begin
  if p_days is null or p_days not between 1 and 366 then raise exception 'invalid_input'; end if;
  if p_user is null or p_user = private.relay_id() then raise exception 'invalid_user'; end if;
  select * into prof from public.profiles p where p.id = p_user for update;
  if not found then raise exception 'not_found'; end if;
  -- A badge without an end date is already better than any number of days.
  if prof.verified_at is not null and prof.verified_until is null then return null; end if;
  until_ts := greatest(coalesce(prof.verified_until, now()), now()) + make_interval(days => p_days);
  perform set_config('relay.badge', 'on', true);
  update public.profiles p
     set verified_at = case when prof.verified_until > now() then coalesce(prof.verified_at, now()) else now() end,
         verified_until = until_ts,
         verification_expiry_notified_at = null
   where p.id = p_user;
  perform set_config('relay.badge', 'off', true);
  perform private.relay_log(p_user, 'verified_days', p_user, null,
    jsonb_build_object('days', p_days, 'reason', left(coalesce(p_reason, ''), 100), 'until', until_ts));
  return until_ts;
end $$;
revoke execute on function private.grant_verified_days(uuid, int, text) from public, anon, authenticated;
