-- Relay v42: Relay AI answers from the user's own account, with no daily limit and a longer memory.
-- relay_ai_context: a daily limit of 0 (or less) means no limit; the last 40 text messages are returned.
-- relay_ai_facts: adds the account: Verified or not, plan, trial, end date and whole days left, friends, joined.

create or replace function public.relay_ai_context(p_user_id uuid, p_daily_limit integer default 0)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  prof public.profiles;
  thread private.relay_threads;
  is_verified boolean := false;
  trial_eligible boolean := false;
  limited boolean := coalesce(p_daily_limit, 0) > 0;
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

  is_verified := prof.verified_at is not null
    and (prof.verified_until is null or prof.verified_until > now());
  trial_eligible := not coalesce(prof.verification_trial_used, false) and not is_verified;

  -- Usage is still counted, for the admin's numbers; it only stops replies when a limit is given.
  insert into private.relay_ai_usage (user_id, day, used, updated_at)
  values (p_user_id, today, 0, now())
  on conflict (user_id, day) do nothing;
  select u.used into used_today from private.relay_ai_usage u
    where u.user_id = p_user_id and u.day = today for update;
  if limited and not is_verified and used_today >= p_daily_limit then
    return jsonb_build_object(
      'ok', true, 'limitReached', true, 'verified', false, 'trialEligible', trial_eligible,
      'dailyLimit', p_daily_limit, 'usedToday', used_today, 'remaining', 0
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

  select coalesce(jsonb_agg(jsonb_build_object('q', f.question, 'a', left(f.answer, 400)) order by f.hits desc), '[]'::jsonb)
  into faq_rows
  from (
    select question, answer, hits
    from private.relay_faq
    where published
    order by hits desc, position asc
    limit 20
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
    'dailyLimit', case when limited then p_daily_limit else null end,
    'usedToday', used_today,
    'remaining', case when limited and not is_verified then greatest(p_daily_limit - used_today, 0) else null end,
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

create or replace function public.relay_ai_facts(p_user_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  rel private.relay_releases;
  req private.relay_verifications;
  paid private.relay_verifications;
  prof public.profiles;
  mine text;
  active boolean;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;

  select r.* into rel from private.relay_releases r order by r.published_at desc nulls last limit 1;
  select d.app_version into mine from private.devices d
    where d.user_id = p_user_id and d.app_version is not null
    order by d.updated_at desc nulls last limit 1;
  select v.* into req from private.relay_verifications v
    where v.user_id = p_user_id and v.status in ('awaiting_payment', 'pending', 'needs_more')
    order by v.created_at desc limit 1;
  select p.* into prof from public.profiles p where p.id = p_user_id;
  active := prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now());
  select v.* into paid from private.relay_verifications v
    where v.user_id = p_user_id and v.status = 'approved'
    order by coalesce(v.decided_at, v.created_at) desc limit 1;

  return jsonb_build_object(
    'currency', coalesce((select s.data ->> 'currency' from private.relay_settings s limit 1), 'NPR'),
    'paymentMethod', coalesce((select s.data ->> 'payment_method' from private.relay_settings s limit 1), 'eSewa'),
    'plans', jsonb_build_array(
      jsonb_build_object('label', '1 month', 'price', private.relay_plan_fee(1)),
      jsonb_build_object('label', '3 months', 'price', private.relay_plan_fee(3)),
      jsonb_build_object('label', '1 year', 'price', private.relay_plan_fee(12))
    ),
    'latestVersion', ltrim(rel.tag, 'v'),
    'latestUrl', rel.url,
    'latestAt', rel.published_at,
    'myAppVersion', mine,
    'openRequest', case when req.id is null then null else jsonb_build_object(
      'status', req.status,
      'plan', private.relay_plan_label(coalesce(req.plan_months, 1)),
      'amount', req.fee,
      'reason', req.reason
    ) end,
    -- The user's own account, so "how many days do I have left?" gets a real answer.
    'account', jsonb_build_object(
      'verified', coalesce(active, false),
      'verifiedSince', case when active then prof.verified_at else null end,
      'verifiedUntil', case when active then prof.verified_until else null end,
      'daysLeft', case when active and prof.verified_until is not null
        then greatest(ceil(extract(epoch from (prof.verified_until - now())) / 86400.0)::int, 0) else null end,
      'expiredOn', case when not coalesce(active, false) and prof.verified_until is not null then prof.verified_until else null end,
      'plan', case when active and paid.id is not null then private.relay_plan_label(coalesce(paid.plan_months, 1)) else null end,
      'onTrial', coalesce(active, false) and paid.id is null and coalesce(prof.verification_trial_used, false),
      'trialUsed', coalesce(prof.verification_trial_used, false),
      'lastPaidOn', paid.decided_at,
      'lastPaidAmount', paid.fee,
      'joined', prof.created_at,
      'friends', (select count(*) from private.friends f where f.a = p_user_id or f.b = p_user_id)
    )
  );
end $function$;

revoke all on function public.relay_ai_context(uuid, integer) from public, anon, authenticated;
revoke all on function public.relay_ai_facts(uuid) from public, anon, authenticated;
grant execute on function public.relay_ai_context(uuid, integer) to service_role;
grant execute on function public.relay_ai_facts(uuid) to service_role;
