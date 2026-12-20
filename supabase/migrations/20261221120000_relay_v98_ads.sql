-- Relay v98: Google AdMob settings, Server-Side Verification (SSV) reward ledger,
-- Rewarded Ads for Relay Verified time (default: 10 ads = 7 days, max 5/day) and extra Relay AI messages,
-- plus Native Ad placement config (Stories and opt-in Channels).

-- 1. Admin-controlled ad configuration (singleton row; ads and channel ads default OFF) ---------------------------
create table private.ad_settings (
  id int primary key default 1 check (id = 1),
  ads_enabled boolean not null default false,
  rewarded_verified_enabled boolean not null default true,
  rewarded_ai_enabled boolean not null default true,
  native_stories_enabled boolean not null default true,
  native_channels_enabled boolean not null default false,
  ads_per_reward int not null default 10 check (ads_per_reward between 1 and 50),
  verified_days_per_reward int not null default 7 check (verified_days_per_reward between 1 and 90),
  daily_verified_ad_cap int not null default 5 check (daily_verified_ad_cap between 1 and 50),
  ai_daily_free_limit int not null default 10 check (ai_daily_free_limit between 0 and 500),
  ai_bonus_per_ad int not null default 5 check (ai_bonus_per_ad between 1 and 50),
  daily_ai_ad_cap int not null default 3 check (daily_ai_ad_cap between 1 and 20),
  story_ad_interval int not null default 3 check (story_ad_interval between 1 and 15),
  channel_ad_interval int not null default 5 check (channel_ad_interval between 2 and 25),
  updated_at timestamptz not null default now(),
  updated_by uuid references public.profiles (id) on delete set null
);

insert into private.ad_settings (id) values (1) on conflict (id) do nothing;

-- 2. Per-user daily rewarded ad counters & progress towards Relay Verified ----------------------------------------
create table private.ad_user_progress (
  user_id uuid primary key references public.profiles (id) on delete cascade,
  verified_ad_progress int not null default 0 check (verified_ad_progress >= 0),
  day date not null default ((now() at time zone 'UTC')::date),
  verified_ads_today int not null default 0 check (verified_ads_today >= 0),
  ai_ads_today int not null default 0 check (ai_ads_today >= 0),
  ai_bonus_today int not null default 0 check (ai_bonus_today >= 0),
  updated_at timestamptz not null default now()
);

-- 3. Idempotent SSV reward ledger (one row per AdMob transaction_id) ----------------------------------------------
create table private.ad_reward_events (
  transaction_id text primary key,
  user_id uuid not null references public.profiles (id) on delete cascade,
  reward_kind text not null check (reward_kind in ('verified', 'ai')),
  ad_unit text,
  ad_network text,
  custom_data text,
  verified_ssv boolean not null default true,
  verified_days_credited int not null default 0 check (verified_days_credited >= 0),
  ai_messages_credited int not null default 0 check (ai_messages_credited >= 0),
  created_at timestamptz not null default now()
);
create index ad_reward_events_user_idx on private.ad_reward_events (user_id, created_at desc);

alter table private.ad_settings enable row level security;
alter table private.ad_user_progress enable row level security;
alter table private.ad_reward_events enable row level security;
revoke all on private.ad_settings, private.ad_user_progress, private.ad_reward_events from public, anon, authenticated;

-- 4. Current ad config & user progress for the signed-in account --------------------------------------------------
create or replace function private.ad_status()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
  uid uuid := private.require_user();
  cfg private.ad_settings;
  prog private.ad_user_progress;
  today date := (now() at time zone 'UTC')::date;
  verified_today int := 0;
  ai_today int := 0;
  ai_bonus int := 0;
  ai_used int := 0;
  prof public.profiles;
  is_verified boolean := false;
  active_until timestamptz := null;
  ads_needed int := 10;
  verified_days int := 7;
  daily_verified_cap int := 5;
begin
  select * into cfg from private.ad_settings where id = 1;
  select * into prog from private.ad_user_progress where user_id = uid;
  if prog.user_id is not null and prog.day = today then
    verified_today := prog.verified_ads_today;
    ai_today := prog.ai_ads_today;
    ai_bonus := prog.ai_bonus_today;
  end if;
  select coalesce(u.used, 0) into ai_used
    from private.relay_ai_usage u
    where u.user_id = uid and u.day = today;
  select p.* into prof from public.profiles p where p.id = uid;
  is_verified := prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now());
  if is_verified then
    active_until := prof.verified_until;
  end if;

  ads_needed := coalesce(cfg.ads_per_reward, 10);
  verified_days := coalesce(cfg.verified_days_per_reward, 7);
  daily_verified_cap := coalesce(cfg.daily_verified_ad_cap, 5);

  return jsonb_build_object(
    'adsEnabled', coalesce(cfg.ads_enabled, false),
    'rewardedVerifiedEnabled', coalesce(cfg.rewarded_verified_enabled, true),
    'rewardedAiEnabled', coalesce(cfg.rewarded_ai_enabled, true),
    'nativeStoriesEnabled', coalesce(cfg.native_stories_enabled, true),
    'nativeChannelsEnabled', coalesce(cfg.native_channels_enabled, false),
    'adsPerReward', ads_needed,
    'verifiedDaysPerReward', verified_days,
    'dailyVerifiedAdCap', daily_verified_cap,
    'aiDailyFreeLimit', coalesce(cfg.ai_daily_free_limit, 10),
    'aiBonusPerAd', coalesce(cfg.ai_bonus_per_ad, 5),
    'dailyAiAdCap', coalesce(cfg.daily_ai_ad_cap, 3),
    'storyAdInterval', coalesce(cfg.story_ad_interval, 3),
    'channelAdInterval', coalesce(cfg.channel_ad_interval, 5),
    'adsDone', coalesce(prog.verified_ad_progress, 0),
    'adsNeeded', ads_needed,
    'verifiedDays', verified_days,
    'adsLeftToday', greatest(daily_verified_cap - verified_today, 0),
    'verifiedAdsToday', verified_today,
    'verifiedUntil', active_until,
    'accountCreatedAt', prof.created_at,
    'aiAdsToday', ai_today,
    'aiAdsRemainingToday', greatest(coalesce(cfg.daily_ai_ad_cap, 3) - ai_today, 0),
    'aiBonusToday', ai_bonus,
    'aiUsedToday', coalesce(ai_used, 0),
    -- Relay AI stays unlimited until ads are on: only then can a person earn more messages.
    'aiLimitReached', (not is_verified)
      and coalesce(cfg.ads_enabled and cfg.rewarded_ai_enabled, false)
      and coalesce(cfg.ai_daily_free_limit, 10) > 0
      and coalesce(ai_used, 0) >= (coalesce(cfg.ai_daily_free_limit, 10) + ai_bonus)
  );
end $function$;

create or replace function public.ad_status()
returns jsonb
language sql
stable
security invoker
set search_path = ''
as $function$ select private.ad_status() $function$;

-- 5. Server-Side Verified AdMob reward grant (service_role ONLY, called by admob-ssv edge function) ---------------
create or replace function private.record_verified_ad_reward(
  p_user_id uuid,
  p_tx_id text,
  p_kind text,
  p_ad_unit text default null,
  p_ad_network text default null,
  p_custom_data text default null,
  p_verified_ssv boolean default true
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  cfg private.ad_settings;
  prog private.ad_user_progress;
  today date := (now() at time zone 'UTC')::date;
  clean_tx text := left(btrim(coalesce(p_tx_id, '')), 160);
  clean_kind text := lower(btrim(coalesce(p_kind, '')));
  verified_today int := 0;
  ai_today int := 0;
  ai_bonus int := 0;
  new_progress int := 0;
  days_earned int := 0;
  ai_earned int := 0;
  verified_until_ts timestamptz := null;
  inserted_tx text;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;
  if p_user_id is null or clean_tx = '' or clean_kind not in ('verified', 'ai') then
    return jsonb_build_object('ok', false, 'reason', 'invalid_input');
  end if;
  if not exists (select 1 from public.profiles p where p.id = p_user_id) then
    return jsonb_build_object('ok', false, 'reason', 'user_not_found');
  end if;

  select * into cfg from private.ad_settings where id = 1;
  if not coalesce(cfg.ads_enabled, false) then
    return jsonb_build_object('ok', false, 'reason', 'ads_disabled');
  end if;

  -- Idempotency gate: AdMob may retry SSV callbacks; never credit the same transaction_id twice.
  insert into private.ad_reward_events (
    transaction_id, user_id, reward_kind, ad_unit, ad_network, custom_data, verified_ssv
  ) values (
    clean_tx, p_user_id, clean_kind, left(p_ad_unit, 120), left(p_ad_network, 60), left(p_custom_data, 200), coalesce(p_verified_ssv, true)
  )
  on conflict (transaction_id) do nothing
  returning transaction_id into inserted_tx;

  if inserted_tx is null then
    return jsonb_build_object('ok', true, 'duplicate', true);
  end if;

  insert into private.ad_user_progress (user_id, day)
    values (p_user_id, today)
    on conflict (user_id) do nothing;
  select * into prog from private.ad_user_progress where user_id = p_user_id for update;

  if prog.day = today then
    verified_today := prog.verified_ads_today;
    ai_today := prog.ai_ads_today;
    ai_bonus := prog.ai_bonus_today;
  end if;

  if clean_kind = 'verified' then
    if not coalesce(cfg.rewarded_verified_enabled, false) then
      return jsonb_build_object('ok', false, 'reason', 'rewarded_verified_disabled');
    end if;
    if verified_today >= cfg.daily_verified_ad_cap then
      return jsonb_build_object(
        'ok', true,
        'capped', true,
        'adsDone', prog.verified_ad_progress,
        'adsNeeded', cfg.ads_per_reward,
        'adsLeftToday', 0
      );
    end if;

    verified_today := verified_today + 1;
    new_progress := prog.verified_ad_progress + 1;

    if new_progress >= cfg.ads_per_reward then
      days_earned := cfg.verified_days_per_reward;
      new_progress := 0;
      -- Defined in v97: extends verified_until by days_earned and returns the new end timestamp.
      verified_until_ts := private.grant_verified_days(
        p_user_id,
        days_earned,
        'Rewarded ads (' || cfg.ads_per_reward::text || ' ads)'
      );
    end if;

    update private.ad_user_progress
       set verified_ad_progress = new_progress,
           day = today,
           verified_ads_today = verified_today,
           ai_ads_today = ai_today,
           ai_bonus_today = ai_bonus,
           updated_at = now()
     where user_id = p_user_id;

    update private.ad_reward_events
       set verified_days_credited = days_earned
     where transaction_id = clean_tx;

    if days_earned > 0 then
      perform private.relay_say(
        p_user_id,
        'Relay Verified is active for ' || days_earned::text || ' more days' ||
          case when verified_until_ts is not null
            then ' (until ' || to_char(verified_until_ts at time zone 'UTC', 'Mon DD, YYYY') || ').'
            else '.' end,
        jsonb_build_object('k', 'system')
      );
    end if;

    return jsonb_build_object(
      'ok', true,
      'kind', 'verified',
      'adsDone', new_progress,
      'adsNeeded', cfg.ads_per_reward,
      'adsLeftToday', greatest(cfg.daily_verified_ad_cap - verified_today, 0),
      'verifiedDaysCredited', days_earned,
      'verifiedUntil', verified_until_ts
    );
  else
    -- clean_kind = 'ai'
    if not coalesce(cfg.rewarded_ai_enabled, false) then
      return jsonb_build_object('ok', false, 'reason', 'rewarded_ai_disabled');
    end if;
    if ai_today >= cfg.daily_ai_ad_cap then
      return jsonb_build_object('ok', true, 'capped', true, 'aiAdsToday', ai_today);
    end if;

    ai_today := ai_today + 1;
    ai_earned := cfg.ai_bonus_per_ad;
    ai_bonus := ai_bonus + ai_earned;

    update private.ad_user_progress
       set day = today,
           verified_ads_today = verified_today,
           ai_ads_today = ai_today,
           ai_bonus_today = ai_bonus,
           updated_at = now()
     where user_id = p_user_id;

    update private.ad_reward_events
       set ai_messages_credited = ai_earned
     where transaction_id = clean_tx;

    perform private.relay_say(
      p_user_id,
      '+' || ai_earned::text || ' extra Relay AI messages unlocked for today! Ask your question below.',
      jsonb_build_object('k', 'system')
    );

    return jsonb_build_object(
      'ok', true,
      'kind', 'ai',
      'aiMessagesCredited', ai_earned,
      'aiAdsToday', ai_today,
      'aiBonusToday', ai_bonus
    );
  end if;
end $function$;

create or replace function public.record_verified_ad_reward(
  p_user_id uuid,
  p_tx_id text,
  p_kind text,
  p_ad_unit text default null,
  p_ad_network text default null,
  p_custom_data text default null,
  p_verified_ssv boolean default true
)
returns jsonb
language sql
security invoker
set search_path = ''
as $function$
  select private.record_verified_ad_reward($1, $2, $3, $4, $5, $6, $7)
$function$;

-- 6. Update relay_ai_context to enforce admin-configured daily free limit + ad-unlocked bonus messages ------------
create or replace function public.relay_ai_context(p_user_id uuid, p_daily_limit integer default 0)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  prof public.profiles;
  thread private.relay_threads;
  cfg private.ad_settings;
  prog private.ad_user_progress;
  is_verified boolean := false;
  trial_eligible boolean := false;
  base_limit int := 0;
  ai_bonus int := 0;
  ai_ads_today int := 0;
  effective_limit int := 0;
  limited boolean := false;
  today date := (now() at time zone 'UTC')::date;
  used_today int := 0;
  recent jsonb;
  faq_rows jsonb;
  s jsonb;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;

  select p.* into prof from public.profiles p where p.id = p_user_id;
  if prof.id is null then
    return jsonb_build_object('ok', false, 'reason', 'not_found');
  end if;

  select t.* into thread from private.relay_threads t where t.user_id = p_user_id;
  if thread.user_id is null then
    return jsonb_build_object('ok', false, 'reason', 'no_thread');
  end if;
  if thread.mode = 'admin' then
    return jsonb_build_object('ok', false, 'reason', 'admin_mode');
  end if;

  select * into cfg from private.ad_settings where id = 1;
  select * into prog from private.ad_user_progress where user_id = p_user_id;
  if prog.user_id is not null and prog.day = today then
    ai_bonus := prog.ai_bonus_today;
    ai_ads_today := prog.ai_ads_today;
  end if;

  base_limit := case
    when coalesce(p_daily_limit, 0) > 0 then p_daily_limit
    -- Unlimited until ads are on: only then can a person earn more messages.
    when coalesce(cfg.ads_enabled and cfg.rewarded_ai_enabled, false) then coalesce(cfg.ai_daily_free_limit, 0)
    else 0
  end;
  effective_limit := base_limit + ai_bonus;
  limited := base_limit > 0;

  is_verified := prof.verified_at is not null
    and (prof.verified_until is null or prof.verified_until > now());
  trial_eligible := not coalesce(prof.verification_trial_used, false) and not is_verified;

  insert into private.relay_ai_usage (user_id, day, used, updated_at)
  values (p_user_id, today, 0, now())
  on conflict (user_id, day) do nothing;
  select u.used into used_today from private.relay_ai_usage u
    where u.user_id = p_user_id and u.day = today for update;

  if limited and not is_verified and used_today >= effective_limit then
    return jsonb_build_object(
      'ok', true,
      'limitReached', true,
      'verified', false,
      'trialEligible', trial_eligible,
      'dailyLimit', effective_limit,
      'baseDailyLimit', base_limit,
      'usedToday', used_today,
      'remaining', 0,
      'rewardedAiEnabled', coalesce(cfg.ads_enabled, false) and coalesce(cfg.rewarded_ai_enabled, false),
      'aiBonusPerAd', coalesce(cfg.ai_bonus_per_ad, 5),
      'aiAdsRemainingToday', greatest(coalesce(cfg.daily_ai_ad_cap, 3) - ai_ads_today, 0)
    );
  end if;

  update private.relay_ai_usage set used = used + 1, updated_at = now()
    where user_id = p_user_id and day = today
    returning used into used_today;

  select st.data into s from private.relay_settings st limit 1;

  select coalesce(jsonb_agg(x order by x.sent_at asc), '[]'::jsonb) into recent
  from (
    select
      case when m.sender_id = private.relay_id() then 'model' else 'user' end as role,
      left(coalesce(m.text, ''), 1200) as text,
      m.sent_at
    from private.messages m
    where m.conversation_id = thread.conversation_id
      and m.deleted_at is null
      and coalesce(m.text, '') <> ''
    order by m.sent_at desc
    limit 40
  ) x;

  select coalesce(jsonb_agg(jsonb_build_object('q', f.question, 'a', left(f.answer, 700)) order by f.hits desc), '[]'::jsonb)
  into faq_rows
  from (
    select question, answer, hits
    from private.relay_faq
    where published
    order by hits desc, position asc
    limit 60
  ) f;

  return jsonb_build_object(
    'ok', true,
    'limitReached', false,
    'verified', is_verified,
    'verifiedUntil', case when is_verified then prof.verified_until else null end,
    'trialEligible', trial_eligible,
    'displayName', prof.display_name,
    'username', prof.username,
    'fee', s -> 'fee',
    'currency', coalesce(s ->> 'currency', 'NPR'),
    'dailyLimit', case when limited then effective_limit else null end,
    'usedToday', used_today,
    'remaining', case when limited and not is_verified then greatest(effective_limit - used_today, 0) else null end,
    'interactionId', case
      when thread.ai_interaction_id is not null
       and thread.ai_interaction_at is not null
       and thread.ai_interaction_at > now() - interval '20 hours'
      then thread.ai_interaction_id
      else null
    end,
    'recent', recent,
    'faq', faq_rows
  );
end $function$;

-- 7. Admin RPC to update ad settings from Relay Admin -> Settings -------------------------------------------------
create or replace function private.relay_admin_save_ad_settings(p_data jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  admin uuid := private.require_relay_admin_for('settings');
  cur private.ad_settings;
  v_ads_per_reward int;
  v_verified_days int;
  v_daily_verified_cap int;
  v_ai_free int;
  v_ai_bonus int;
  v_daily_ai_cap int;
  v_story_int int;
  v_channel_int int;
begin
  if p_data is null or jsonb_typeof(p_data) <> 'object' then
    raise exception 'invalid_settings';
  end if;
  select * into cur from private.ad_settings where id = 1 for update;

  v_ads_per_reward := coalesce((p_data ->> 'adsPerReward')::int, cur.ads_per_reward);
  v_verified_days := coalesce((p_data ->> 'verifiedDaysPerReward')::int, cur.verified_days_per_reward);
  v_daily_verified_cap := coalesce((p_data ->> 'dailyVerifiedAdCap')::int, cur.daily_verified_ad_cap);
  v_ai_free := coalesce((p_data ->> 'aiDailyFreeLimit')::int, cur.ai_daily_free_limit);
  v_ai_bonus := coalesce((p_data ->> 'aiBonusPerAd')::int, cur.ai_bonus_per_ad);
  v_daily_ai_cap := coalesce((p_data ->> 'dailyAiAdCap')::int, cur.daily_ai_ad_cap);
  v_story_int := coalesce((p_data ->> 'storyAdInterval')::int, cur.story_ad_interval);
  v_channel_int := coalesce((p_data ->> 'channelAdInterval')::int, cur.channel_ad_interval);

  if v_ads_per_reward not between 1 and 50
     or v_verified_days not between 1 and 90
     or v_daily_verified_cap not between 1 and 50
     or v_ai_free not between 0 and 500
     or v_ai_bonus not between 1 and 50
     or v_daily_ai_cap not between 1 and 20
     or v_story_int not between 1 and 15
     or v_channel_int not between 2 and 25 then
    raise exception 'invalid_settings';
  end if;

  update private.ad_settings
     set ads_enabled = coalesce((p_data ->> 'adsEnabled')::boolean, cur.ads_enabled),
         rewarded_verified_enabled = coalesce((p_data ->> 'rewardedVerifiedEnabled')::boolean, cur.rewarded_verified_enabled),
         rewarded_ai_enabled = coalesce((p_data ->> 'rewardedAiEnabled')::boolean, cur.rewarded_ai_enabled),
         native_stories_enabled = coalesce((p_data ->> 'nativeStoriesEnabled')::boolean, cur.native_stories_enabled),
         native_channels_enabled = coalesce((p_data ->> 'nativeChannelsEnabled')::boolean, cur.native_channels_enabled),
         ads_per_reward = v_ads_per_reward,
         verified_days_per_reward = v_verified_days,
         daily_verified_ad_cap = v_daily_verified_cap,
         ai_daily_free_limit = v_ai_free,
         ai_bonus_per_ad = v_ai_bonus,
         daily_ai_ad_cap = v_daily_ai_cap,
         story_ad_interval = v_story_int,
         channel_ad_interval = v_channel_int,
         updated_at = now(),
         updated_by = admin
   where id = 1;

  perform private.relay_log(admin, 'ad_settings', null, null, p_data);
  return private.ad_status();
end $function$;

create or replace function public.relay_admin_save_ad_settings(p_data jsonb)
returns jsonb
language sql
security invoker
set search_path = ''
as $function$ select private.relay_admin_save_ad_settings($1) $function$;

-- 8. Permissions --------------------------------------------------------------------------------------------------
revoke all on function
  private.ad_status(),
  public.ad_status(),
  private.record_verified_ad_reward(uuid, text, text, text, text, text, boolean),
  public.record_verified_ad_reward(uuid, text, text, text, text, text, boolean),
  private.relay_admin_save_ad_settings(jsonb),
  public.relay_admin_save_ad_settings(jsonb),
  public.relay_ai_context(uuid, integer)
from public, anon, authenticated;

grant execute on function
  private.ad_status(),
  public.ad_status(),
  private.relay_admin_save_ad_settings(jsonb),
  public.relay_admin_save_ad_settings(jsonb)
to authenticated;

grant execute on function
  private.record_verified_ad_reward(uuid, text, text, text, text, text, boolean),
  public.record_verified_ad_reward(uuid, text, text, text, text, text, boolean),
  public.relay_ai_context(uuid, integer)
to service_role;
