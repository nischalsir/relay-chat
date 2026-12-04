-- Relay v32: Relay AI never answered. relay_ai_context read the FAQ with columns that don't exist
-- (active, sort_order); the table has published and position. Same function, those two names fixed.

create or replace function public.relay_ai_context(p_user_id uuid, p_daily_limit int default 20)
returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  prof public.profiles;
  thread private.relay_threads;
  is_verified boolean := false;
  trial_eligible boolean := false;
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

  if not is_verified then
    insert into private.relay_ai_usage (user_id, day, used, updated_at)
    values (p_user_id, today, 0, now())
    on conflict (user_id, day) do nothing;

    select u.used into used_today
    from private.relay_ai_usage u
    where u.user_id = p_user_id and u.day = today
    for update;

    if used_today >= p_daily_limit then
      return jsonb_build_object(
        'ok', true,
        'limitReached', true,
        'verified', false,
        'trialEligible', trial_eligible,
        'dailyLimit', p_daily_limit,
        'usedToday', used_today,
        'remaining', 0
      );
    end if;

    update private.relay_ai_usage
       set used = used + 1,
           updated_at = now()
     where user_id = p_user_id and day = today
    returning used into used_today;
  else
    select coalesce(u.used, 0) into used_today
    from private.relay_ai_usage u
    where u.user_id = p_user_id and u.day = today;
  end if;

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
    limit 12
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
    'dailyLimit', p_daily_limit,
    'usedToday', used_today,
    'remaining', case when is_verified then null else greatest(p_daily_limit - used_today, 0) end,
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
end $$;

revoke all on function public.relay_ai_context(uuid, int) from public, anon, authenticated;
grant execute on function public.relay_ai_context(uuid, int) to service_role;
