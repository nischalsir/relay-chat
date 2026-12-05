-- Relay v33: asking Relay for a verification plan by length works.
-- "I want to buy 1 year verification" used to start the 1-month payment every time. Now:
--   * a length Relay sells (1 month, 3 months, 1 year) starts that plan's payment straight away;
--   * a length it doesn't sell (2 years, 6 months, lifetime...) says which plans exist, with buttons;
--   * no length at all shows the plans with buttons (and the free trial, if still unused).

-- Which plan length the words ask for: 1, 3 or 12 months; 0 for a length Relay doesn't sell; null for none.
create or replace function private.relay_wanted_months(q text) returns int
language plpgsql immutable set search_path = '' as $$
declare
  m text[];
  n int;
  found int[] := '{}';
  unit text;
begin
  for m in select regexp_matches(coalesce(q, ''),
      '\m(\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve|a|an|half)\s*(years?|yrs?|months?|mos?|weeks?|wks?|days?)\M', 'g')
  loop
    n := case m[1]
      when 'a' then 1 when 'an' then 1 when 'one' then 1 when 'two' then 2 when 'three' then 3 when 'four' then 4
      when 'five' then 5 when 'six' then 6 when 'seven' then 7 when 'eight' then 8 when 'nine' then 9
      when 'ten' then 10 when 'twelve' then 12 when 'half' then -1
      else least(m[1]::bigint, 1000)::int end;
    unit := left(m[2], 1);
    found := found || case
      when unit = 'y' and n = 1 then 12
      when unit = 'y' then 0                 -- 2 years, half a year...
      when unit = 'm' and n in (1, 3, 12) then n
      when unit = 'm' then 0                 -- 6 months, 2 months...
      else 0                                 -- weeks, days
    end;
  end loop;
  if q ~ '\m(yearly|annual|annually)\M' then found := found || 12; end if;
  if q ~ '\m(quarterly)\M' then found := found || 3; end if;
  if q ~ '\m(monthly)\M' then found := found || 1; end if;
  if q ~ '\m(lifetime|forever|permanent|permanently)\M' then found := found || 0; end if;

  if cardinality(found) = 0 then return null; end if;
  -- One clear choice only; "1 month or 1 year" gets the list instead.
  if (select count(distinct x) from unnest(found) x) > 1 then
    return case when 0 = any(found) then 0 else null end;
  end if;
  return found[1];
end $$;

-- The plans with their prices, and a button for each.
create or replace function private.relay_plan_menu(uid uuid, unsupported boolean default false) returns void
language plpgsql security definer set search_path = '' as $$
declare
  curr text := coalesce((select s.data ->> 'currency' from private.relay_settings s limit 1), 'NPR');
  prof public.profiles;
  trial boolean := false;
  chips jsonb := '[]'::jsonb;
begin
  select p.* into prof from public.profiles p where p.id = uid;
  trial := prof.id is not null and not coalesce(prof.verification_trial_used, false)
    and not (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now()));
  if trial then chips := chips || to_jsonb('Try free for 1 month'::text); end if;
  chips := chips || jsonb_build_array('1 month plan', '3 months plan', '1 year plan');

  perform private.relay_say(uid,
    case when unsupported then E'We only have these Relay Verified plans right now:\n' else E'Relay Verified plans:\n' end ||
      E'\n• 1 month: ' || curr || ' ' || private.relay_plan_fee(1)::text ||
      E'\n• 3 months: ' || curr || ' ' || private.relay_plan_fee(3)::text || ' (save 15%)' ||
      E'\n• 1 year: ' || curr || ' ' || private.relay_plan_fee(12)::text || ' (save 30%)' ||
      case when trial then E'\n\nNew to Verified? Your first month can be free.' else '' end ||
      E'\n\nTap a plan to get its payment details.',
    jsonb_build_object('k', 'auto', 'chips', chips));
end $$;

revoke all on function private.relay_wanted_months(text) from public, anon, authenticated;
revoke all on function private.relay_plan_menu(uuid, boolean) from public, anon, authenticated;

create or replace function private.relay_answer(uid uuid, words text)
 returns void
 language plpgsql
 security definer
 set search_path to ''
as $function$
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
  wants_verify boolean;
  asks_plans boolean;
  months int;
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

  wants_verify := q in ('get verified', 'verify', 'verification', 'verify me', 'get verification')
    or (q ~ '\m(verify|verified|verification|tick|badge)\M'
        and q ~ '\m(get|want|wanna|apply|request|start|need|become|pay|buy|purchase|subscribe|renew|extend|how do i|how can i)\M'
        and q !~ '\m(mean|means|meaning|what is|whats|why)\M');
  asks_plans := (q ~ '\m(plan|plans|subscription|subscriptions|price|prices|pricing|cost|costs|how much)\M'
        and q ~ '\m(verify|verified|verification|tick|badge)\M')
    or (q ~ '\m(plan|plans|subscription)\M' and private.relay_wanted_months(q) is not null);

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
      perform private.relay_start_paid_verification_plan(uid, 1);
    end if;
  elsif q in ('pay for 1 year', 'renew 1 year', '1 year plan', '12 months') then
    if private.relay_feature('verification') then perform private.relay_start_paid_verification_plan(uid, 12);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('pay for 3 months', 'renew 3 months', '3 months plan', '3 months') then
    if private.relay_feature('verification') then perform private.relay_start_paid_verification_plan(uid, 3);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif q in ('pay for 1 month', 'renew verification', 'renew', 'extend verification', '1 month plan') then
    if private.relay_feature('verification') then perform private.relay_start_paid_verification_plan(uid, 1);
    else perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto')); end if;
  elsif wants_verify or asks_plans then
    if not private.relay_feature('verification') then
      perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    else
      months := private.relay_wanted_months(q);
      if months in (1, 3, 12) then
        perform private.relay_start_paid_verification_plan(uid, months);
      else
        -- A length Relay doesn't sell, or none given: show the plans to choose from.
        perform private.relay_plan_menu(uid, coalesce(months = 0, false));
      end if;
    end if;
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
    if private.relay_poke_ai(uid, words) then
      return;
    end if;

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
end $function$;
