begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions;

select no_plan();

-- Local in-transaction stub for v97's private.grant_verified_days when running before v97 is merged.
-- Never defined in v98 migration; rolled back cleanly when this test ends.
do $$
begin
  if to_regprocedure('private.grant_verified_days(uuid,integer,text)') is null then
    execute $stub$
      create function private.grant_verified_days(p_user uuid, p_days int, p_reason text)
      returns timestamptz
      language plpgsql
      security definer
      set search_path = ''
      as $fn$
      declare
        base timestamptz;
        until_ts timestamptz;
      begin
        select greatest(coalesce(p.verified_until, now()), now()) into base
          from public.profiles p where p.id = p_user;
        until_ts := base + make_interval(days => p_days);
        perform set_config('relay.badge', 'on', true);
        update public.profiles
           set verified_at = coalesce(verified_at, now()),
               verified_until = until_ts
         where id = p_user;
        perform set_config('relay.badge', 'off', true);
        return until_ts;
      end $fn$;
    $stub$;
  end if;
end $$;

insert into auth.users (id, email, email_confirmed_at) values
  ('00000000-0000-0000-0000-0000000000f1', 'ads_owner@example.com', now()),
  ('00000000-0000-0000-0000-0000000000f2', 'ads_user@example.com', now());

update public.profiles set username = 'ads_owner', display_name = 'Ads Owner'
  where id = '00000000-0000-0000-0000-0000000000f1';
update public.profiles set username = 'ads_user', display_name = 'Ads User'
  where id = '00000000-0000-0000-0000-0000000000f2';

insert into private.relay_admins (user_id, role)
  values ('00000000-0000-0000-0000-0000000000f1', 'owner')
  on conflict (user_id) do update set role = 'owner';

create function pg_temp.owner_id() returns uuid language sql immutable as $$ select '00000000-0000-0000-0000-0000000000f1'::uuid $$;
create function pg_temp.user_id() returns uuid language sql immutable as $$ select '00000000-0000-0000-0000-0000000000f2'::uuid $$;

create function pg_temp.act_as(uid uuid) returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('sub', uid, 'role', 'authenticated')::text, true);
  execute 'set local role authenticated';
end $$;

create function pg_temp.act_as_service() returns void language plpgsql as $$
begin
  perform set_config('request.jwt.claims', json_build_object('role', 'service_role')::text, true);
  execute 'set local role service_role';
end $$;

grant execute on all functions in schema pg_temp to public;

-- 1. Defaults: ads_enabled = false, native_channels_enabled = false, 10 ads = 7 days, max 5/day --------------------
select pg_temp.act_as(pg_temp.user_id());
select is((public.ad_status() ->> 'adsEnabled')::boolean, false, 'ads_enabled defaults to false');
select is((public.ad_status() ->> 'nativeChannelsEnabled')::boolean, false, 'native_channels_enabled defaults to false');
select is((public.ad_status() ->> 'adsDone')::int, 0, 'adsDone starts at 0');
select is((public.ad_status() ->> 'adsNeeded')::int, 10, 'adsNeeded defaults to 10');
select is((public.ad_status() ->> 'verifiedDays')::int, 7, 'verifiedDays defaults to 7');
select is((public.ad_status() ->> 'adsLeftToday')::int, 5, 'adsLeftToday defaults to 5');
select ok(public.ad_status() ? 'verifiedUntil', 'ad_status includes verifiedUntil key');
select ok(public.ad_status() ? 'aiAdsRemainingToday', 'ad_status includes AI fields');
select throws_ok(
  $$ select public.record_verified_ad_reward(pg_temp.user_id(), 'tx-client-spoof', 'verified') $$,
  '42501',
  null,
  'authenticated clients cannot call record_verified_ad_reward directly'
);
reset role;

-- 2. Ads off: SSV callback is refused and counts nothing ----------------------------------------------------------
select pg_temp.act_as_service();
select is(
  public.record_verified_ad_reward(pg_temp.user_id(), 'tx-while-off', 'verified') ->> 'reason',
  'ads_disabled',
  'when ads_enabled is false, rewards are rejected'
);
reset role;
select pg_temp.act_as(pg_temp.user_id());
select is((public.ad_status() ->> 'adsDone')::int, 0, 'adsDone stays 0 when ads are off');
reset role;

-- 3. Admin enables ads --------------------------------------------------------------------------------------------
select pg_temp.act_as(pg_temp.owner_id());
select is(
  (public.relay_admin_save_ad_settings(jsonb_build_object('adsEnabled', true)) ->> 'adsEnabled')::boolean,
  true,
  'admin can enable ads'
);
reset role;

-- 4. Star reward kind is rejected; only verified and ai exist -----------------------------------------------------
select pg_temp.act_as_service();
select is(
  public.record_verified_ad_reward(pg_temp.user_id(), 'tx-star-rejected', 'stars') ->> 'reason',
  'invalid_input',
  'stars reward kind is rejected'
);

-- 5. Duplicate callback (same transaction_id) is counted only once ------------------------------------------------
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-1', 'verified') ->> 'adsDone')::int,
  1,
  'first verified ad callback counts as 1'
);
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-1', 'verified') ->> 'duplicate')::boolean,
  true,
  'duplicate transaction_id is ignored'
);
reset role;
select pg_temp.act_as(pg_temp.user_id());
select is((public.ad_status() ->> 'adsDone')::int, 1, 'duplicate did not double-count adsDone');
select is((public.ad_status() ->> 'adsLeftToday')::int, 4, 'adsLeftToday decreased by 1 only');
reset role;

-- 6. Daily cap: 5 ads/day max, 6th on same day is capped ----------------------------------------------------------
select pg_temp.act_as_service();
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-2', 'verified') ->> 'adsDone')::int, 2, 'ad 2');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-3', 'verified') ->> 'adsDone')::int, 3, 'ad 3');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-4', 'verified') ->> 'adsDone')::int, 4, 'ad 4');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-5', 'verified') ->> 'adsDone')::int, 5, 'ad 5');
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-6-capped', 'verified') ->> 'capped')::boolean,
  true,
  '6th ad on same day hits daily cap'
);
reset role;
select pg_temp.act_as(pg_temp.user_id());
select is((public.ad_status() ->> 'adsDone')::int, 5, 'capped 6th ad did not increment adsDone');
select is((public.ad_status() ->> 'adsLeftToday')::int, 0, 'adsLeftToday is 0 at cap');
reset role;

-- 7. Next day: reaching 10 ads grants 7 days Verified via private.grant_verified_days and resets count to 0 -------
update private.ad_user_progress
   set day = ((now() at time zone 'UTC')::date - 1)
 where user_id = pg_temp.user_id();

select pg_temp.act_as_service();
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-6', 'verified') ->> 'adsDone')::int, 6, 'day 2 ad 6');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-7', 'verified') ->> 'adsDone')::int, 7, 'day 2 ad 7');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-8', 'verified') ->> 'adsDone')::int, 8, 'day 2 ad 8');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-9', 'verified') ->> 'adsDone')::int, 9, 'day 2 ad 9');
select is(
  (select p.verified_until is null from public.profiles p where p.id = pg_temp.user_id()),
  true,
  'not verified yet at 9 ads'
);

-- Ad 10 triggers grant_verified_days(uid, 7, ...) and resets progress to 0
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-v-10', 'verified') ->> 'verifiedDaysCredited')::int,
  7,
  '10th ad grants 7 days of Relay Verified'
);
reset role;

select pg_temp.act_as(pg_temp.user_id());
select is((public.ad_status() ->> 'adsDone')::int, 0, 'adsDone resets to 0 after reaching 10');
select ok(
  (public.ad_status() ->> 'verifiedUntil') is not null,
  'ad_status returns verifiedUntil after reward'
);
reset role;
select ok(
  (select p.verified_until > now() + interval '6 days' from public.profiles p where p.id = pg_temp.user_id()),
  'profiles.verified_until extended by 7 days'
);

-- 8. Extra Relay AI reward ('ai') works and respects daily cap & idempotency --------------------------------------
select pg_temp.act_as_service();
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-ai-1', 'ai') ->> 'aiMessagesCredited')::int,
  5,
  'ai reward grants 5 extra messages'
);
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-ai-1', 'ai') ->> 'duplicate')::boolean,
  true,
  'duplicate ai callback is ignored'
);
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-ai-2', 'ai') ->> 'aiMessagesCredited')::int, 5, 'ai ad 2');
select is((public.record_verified_ad_reward(pg_temp.user_id(), 'tx-ai-3', 'ai') ->> 'aiMessagesCredited')::int, 5, 'ai ad 3');
select is(
  (public.record_verified_ad_reward(pg_temp.user_id(), 'tx-ai-4', 'ai') ->> 'capped')::boolean,
  true,
  '4th ai ad on same day hits daily cap of 3'
);
reset role;

-- Relay AI's daily limit exists only while ads can lift it -----------------------------------------------------------
select private.relay_say(pg_temp.owner_id(), 'hello', jsonb_build_object('k', 'auto'));
insert into private.relay_ai_usage (user_id, day, used) values (pg_temp.owner_id(), (now() at time zone 'UTC')::date, 500)
  on conflict (user_id, day) do update set used = 500;
select pg_temp.act_as_service();
select is((public.relay_ai_context(pg_temp.owner_id()) ->> 'limitReached')::boolean, true, 'ads on: the daily limit counts');
reset role;
update private.ad_settings set ads_enabled = false;
select pg_temp.act_as_service();
select is((public.relay_ai_context(pg_temp.owner_id()) ->> 'limitReached')::boolean, false, 'ads off: Relay AI has no limit');
reset role;
select pg_temp.act_as(pg_temp.owner_id());
select is((public.ad_status() ->> 'aiLimitReached')::boolean, false, 'and the app hears the same');
reset role;

select * from finish();
rollback;
