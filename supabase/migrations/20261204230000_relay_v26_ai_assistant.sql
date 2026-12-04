-- Relay v26: Official Relay AI Assistant (powered by Gemini via relay-ai Edge Function)
-- Free tier: 20 AI replies/day (UTC). Verified users: Unlimited Relay AI.
-- Admin takeover (thread.mode = 'admin') automatically pauses AI replies.

-- 1. Daily AI usage table (private) ------------------------------------------------------------------
create table if not exists private.relay_ai_usage (
  user_id uuid not null references auth.users (id) on delete cascade,
  day date not null default ((now() at time zone 'UTC')::date),
  used int not null default 0 check (used >= 0),
  updated_at timestamptz not null default now(),
  primary key (user_id, day)
);

-- 2. Multi-turn Gemini Interaction tracking on relay_threads -----------------------------------------
alter table private.relay_threads
  add column if not exists ai_interaction_id text,
  add column if not exists ai_interaction_at timestamptz;

-- 3. Async trigger helper calling the relay-ai Edge Function via pg_net ------------------------------
create or replace function private.relay_poke_ai(uid uuid, words text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  ai_url text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'relay_ai_url');
  push_url text;
  secret text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_hook_secret');
begin
  if secret is null then return false; end if;
  if ai_url is null then
    select s.decrypted_secret into push_url from vault.decrypted_secrets s where s.name = 'push_url';
    if push_url is null then return false; end if;
    ai_url := regexp_replace(push_url, '/push-dispatch/?$', '/relay-ai');
  end if;
  perform net.http_post(
    url := ai_url,
    body := jsonb_build_object(
      'user_id', uid,
      'text', left(coalesce(words, ''), 2000)
    ),
    headers := jsonb_build_object(
      'content-type', 'application/json',
      'x-hook-secret', secret
    ),
    timeout_milliseconds := 10000
  );
  return true;
exception when others then
  raise warning 'relay_poke_ai failed: %', sqlerrm;
  return false;
end $$;

-- 4. Service-role RPC: load user context, FAQ, recent chat history & check/increment daily quota -----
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
    where active
    order by hits desc, sort_order asc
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

-- 5. Service-role RPC: store AI reply into Official Relay chat ---------------------------------------
create or replace function public.relay_ai_reply(
  p_user_id uuid,
  p_text text,
  p_chips jsonb default '[]'::jsonb,
  p_interaction_id text default null,
  p_needs_admin boolean default false
) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  clean_text text := btrim(coalesce(p_text, ''));
  msg_id uuid;
begin
  if coalesce(auth.role(), '') <> 'service_role' then
    raise exception 'forbidden';
  end if;
  if clean_text = '' then
    raise exception 'empty_reply';
  end if;

  if p_interaction_id is not null or p_needs_admin then
    update private.relay_threads t
       set ai_interaction_id = coalesce(p_interaction_id, t.ai_interaction_id),
           ai_interaction_at = case when p_interaction_id is not null then now() else t.ai_interaction_at end,
           needs_admin = case when p_needs_admin then true else t.needs_admin end
     where t.user_id = p_user_id;
  end if;

  msg_id := private.relay_say(
    p_user_id,
    clean_text,
    jsonb_build_object(
      'k', 'ai',
      'chips', coalesce(p_chips, '[]'::jsonb)
    )
  );
  return msg_id;
end $$;

revoke all on function public.relay_ai_reply(uuid, text, jsonb, text, boolean) from public, anon, authenticated;
grant execute on function public.relay_ai_reply(uuid, text, jsonb, text, boolean) to service_role;

-- 6. Update relay_menu & relay_answer to route natural messages to Relay AI --------------------------
create or replace function private.relay_menu(uid uuid) returns void
language sql security definer set search_path = '' as $$
  select private.relay_say(
    uid,
    E'Hi! I''m Relay AI — ask me anything (about Relay or anything else), or pick a shortcut below:',
    jsonb_build_object(
      'k', 'auto',
      'chips', jsonb_build_array('Get verified', 'Verification status', 'Report a problem', 'Send feedback', 'Talk to a person')
    )
  )
$$;

create or replace function private.relay_answer(uid uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  q text := private.relay_words(words);
  thread private.relay_threads;
  best_id uuid;
  best_question text;
  best_answer text;
  best_score real;
  others jsonb;
  prof public.profiles;
  until_ts timestamptz;
begin
  select t.* into thread from private.relay_threads t where t.user_id = uid for update;
  if (select count(*) from private.messages m where m.conversation_id = thread.conversation_id and m.sender_id = uid
      and m.sent_at > clock_timestamp() - interval '1 minute') > 12 then
    return;
  end if;

  if thread.awaiting is not null then
    if q in ('cancel', 'stop', 'never mind', 'nevermind') then
      update private.relay_threads t set awaiting = null where t.user_id = uid;
      perform private.relay_say(uid, 'Okay, cancelled.', jsonb_build_object('k', 'auto'));
    else
      perform private.relay_open_ticket(uid, thread.awaiting, words);
    end if;
    return;
  end if;

  if q in ('menu', 'options', 'start', '/menu', '/help') then
    perform private.relay_menu(uid);
  elsif q in ('new chat', 'reset chat', 'reset ai', 'clear ai', '/reset') then
    update private.relay_threads t set ai_interaction_id = null, ai_interaction_at = null where t.user_id = uid;
    perform private.relay_say(uid, 'Started a fresh AI conversation! What would you like to talk about?', jsonb_build_object('k', 'ai'));
  elsif q in ('try free for 1 month', 'start 1 month free trial', 'free trial', 'claim trial') then
    select p.* into prof from public.profiles p where p.id = uid for update;
    if prof.id is not null and not prof.verification_trial_used
        and not (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now())) then
      until_ts := now() + interval '1 month';
      perform set_config('relay.badge', 'on', true);
      update public.profiles p
         set verified_at = now(), verified_until = until_ts,
             verification_trial_used = true, verification_expiry_notified_at = null
       where p.id = uid;
      perform set_config('relay.badge', 'off', true);
      perform private.relay_log(uid, 'verification_trial_claimed', uid, null, jsonb_build_object('until', until_ts));
      perform private.relay_say(uid,
        E'Welcome to Relay Verified! \U0001F389\nYour free 1-month trial is active until ' ||
          to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') || '.',
        jsonb_build_object('k', 'verification', 'stage', 'approved'));
    else
      perform private.relay_start_paid_verification(uid);
    end if;
  elsif q in ('pay for 1 month', 'renew verification', 'renew', 'extend verification') then
    if private.relay_feature('verification') then perform private.relay_start_paid_verification(uid);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('get verified', 'verify', 'verification', 'verify me', 'get verification')
      or (q ~ '\m(verify|verified|verification|tick|badge)\M'
          and q ~ '\m(get|want|apply|request|start|need|become|pay|buy|how do i|how can i)\M'
          and q !~ '\m(mean|means|meaning|what is|whats|why)\M') then
    if private.relay_feature('verification') then perform private.relay_start_verification(uid);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('verification status', 'my status') then
    perform private.relay_status(uid);
  elsif q in ('talk to a person', 'human', 'agent', 'admin', 'talk to someone', 'support') then
    update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
    perform private.relay_say(uid, private.relay_text('human'), jsonb_build_object('k', 'auto'));
  elsif private.relay_feature('tickets') and q in ('report a problem', 'report', 'report a bug', 'bug', 'send feedback', 'feedback') then
    update private.relay_threads t set awaiting = case when q like '%feedback%' then 'feedback'
        when q like '%bug%' then 'bug' else 'report' end
      where t.user_id = uid;
    perform private.relay_say(uid, case when q like '%feedback%'
        then 'What would you like to tell us? Send it in one message (or "cancel").'
        else 'Tell us what happened in one message: who or what, and when. (Or "cancel".)' end,
      jsonb_build_object('k', 'auto'));
  else
    -- Route everything else (general chat, Relay questions, greetings) to Relay AI asynchronously!
    if private.relay_poke_ai(uid, words) then
      return;
    end if;

    -- Fallback to built-in FAQ search if Relay AI Edge Function webhook isn't configured
    if private.relay_feature('faq') then
      select s.id, s.question, s.answer, s.score into best_id, best_question, best_answer, best_score
        from private.relay_faq_search(words, 1) s;
    end if;
    if best_id is not null and best_score >= 0.45 then
      update private.relay_faq f set hits = f.hits + 1 where f.id = best_id;
      select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.id <> best_id and s.score >= 0.25;
      perform private.relay_say(uid, best_answer, jsonb_build_object('k', 'auto', 'title', best_question, 'faq', best_id,
        'chips', coalesce(others, '[]'::jsonb) || jsonb_build_array('Talk to a person')));
    else
      if private.relay_feature('faq') then
        select jsonb_agg(s.question) into others from private.relay_faq_search(words, 3) s where s.score >= 0.25;
      end if;
      update private.relay_threads t set needs_admin = true, resolved_at = null where t.user_id = uid;
      perform private.relay_say(uid, private.relay_text('unknown') ||
          case when others is not null then E'\nThese might help meanwhile:' else '' end,
        jsonb_build_object('k', 'auto', 'chips', coalesce(others, '[]'::jsonb)));
    end if;
  end if;
end $$;
