-- Relay v27: 1-Month, 3-Month (15% off), and 1-Year (30% off) Relay Verified subscription plans

alter table private.relay_verifications
  add column if not exists plan_months int not null default 1 check (plan_months in (1, 3, 12));

create or replace function private.relay_plan_fee(p_months int) returns numeric
language sql stable security definer set search_path = '' as $$
  select case p_months
    when 3 then round(((s.data ->> 'fee')::numeric) * 3 * 0.85)
    when 12 then round(((s.data ->> 'fee')::numeric) * 12 * 0.70)
    else (s.data ->> 'fee')::numeric
  end
  from private.relay_settings s
  limit 1
$$;

create or replace function private.relay_plan_label(p_months int) returns text
language sql immutable set search_path = '' as $$
  select case p_months
    when 3 then '3 months'
    when 12 then '1 year (12 months)'
    else '1 month'
  end
$$;

create or replace function private.relay_payment_card(request uuid, stage text) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object(
    'k', 'verification',
    'stage', stage,
    'request', request,
    'fee', coalesce(v.fee, (s.data ->> 'fee')::numeric),
    'currency', coalesce(v.currency, s.data ->> 'currency', 'NPR'),
    'planMonths', coalesce(v.plan_months, 1),
    'planLabel', private.relay_plan_label(coalesce(v.plan_months, 1)),
    'method', s.data ->> 'payment_method',
    'note', s.data ->> 'payment_note',
    'qr', s.data ->> 'qr_path',
    'requirements', coalesce(s.data -> 'requirements', '[]'::jsonb)
  )
  from private.relay_settings s
  left join private.relay_verifications v on v.id = request
  limit 1
$$;

create or replace function private.relay_set_badge(uid uuid, verified boolean, months int default 1) returns void
language plpgsql security definer set search_path = '' as $$
declare
  add_months int := case when months in (1, 3, 12) then months else 1 end;
begin
  perform set_config('relay.badge', 'on', true);
  if verified then
    update public.profiles p
       set verified_at = coalesce(p.verified_at, now()),
           verified_until = greatest(coalesce(p.verified_until, now()), now()) + make_interval(months => add_months),
           verification_trial_used = true,
           verification_expiry_notified_at = null
     where p.id = uid;
  else
    update public.profiles p
       set verified_at = null,
           verified_until = null,
           verification_expiry_notified_at = null
     where p.id = uid;
  end if;
  perform set_config('relay.badge', 'off', true);
end $$;

create or replace function private.relay_admin_decide(request uuid, decision text, why text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  admin uuid := private.require_relay_admin();
  v private.relay_verifications;
  said text := nullif(btrim(coalesce(why, '')), '');
  months int;
  until_ts timestamptz;
begin
  if decision not in ('approve', 'reject', 'more') then raise exception 'invalid_decision'; end if;
  if decision <> 'approve' and said is null then raise exception 'reason_needed'; end if;
  if char_length(said) > 500 then raise exception 'invalid_text'; end if;
  select x.* into v from private.relay_verifications x where x.id = request for update;
  if v.id is null then raise exception 'not_found'; end if;
  if v.status not in ('pending', 'needs_more', 'awaiting_payment') then raise exception 'already_decided'; end if;
  if decision = 'approve' and not exists (select 1 from private.relay_receipts r where r.request_id = request) then
    raise exception 'no_receipt';
  end if;
  months := coalesce(v.plan_months, 1);
  update private.relay_verifications x set
      status = case decision when 'approve' then 'approved' when 'reject' then 'rejected' else 'needs_more' end,
      decided_at = case when decision = 'more' then null else now() end,
      decided_by = admin,
      reason = said
    where x.id = request;
  perform private.relay_log(admin, 'verification_' || decision, v.user_id, request,
    jsonb_build_object('reason', said, 'planMonths', months));
  if decision = 'approve' then
    perform private.relay_set_badge(v.user_id, true, months);
    select p.verified_until into until_ts from public.profiles p where p.id = v.user_id;
    perform private.relay_say(
      v.user_id,
      private.relay_text('approved') || E'\nPlan: ' || private.relay_plan_label(months) ||
        case when until_ts is not null then ' (active until ' || to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') || ').' else '.' end,
      jsonb_build_object('k', 'verification', 'stage', 'approved', 'request', request, 'planMonths', months)
    );
  elsif decision = 'reject' then
    perform private.relay_say(v.user_id, replace(private.relay_text('rejected'), '{reason}', said) ||
        case when coalesce((private.relay_setting('{allow_resubmit}'))::boolean, true)
          then E'\nYou can apply again: type "verify".' else '' end,
      jsonb_build_object('k', 'verification', 'stage', 'rejected', 'request', request, 'reason', said));
  else
    perform private.relay_say(v.user_id, replace(private.relay_text('more_info'), '{reason}', said),
      private.relay_payment_card(request, 'more') || jsonb_build_object('reason', said));
  end if;
end $$;

create or replace function private.relay_start_paid_verification_plan(uid uuid, p_months int default 1) returns void
language plpgsql security definer set search_path = '' as $$
declare
  months int := case when p_months in (1, 3, 12) then p_months else 1 end;
  open_one private.relay_verifications;
  request uuid;
  plan_fee numeric := private.relay_plan_fee(months);
  curr text;
  method text;
begin
  select v.* into open_one from private.relay_verifications v
    where v.user_id = uid and v.status in ('awaiting_payment', 'pending', 'needs_more');
  if open_one.id is not null and open_one.status = 'pending' then
    perform private.relay_say(uid, 'Your receipt is with the Relay team for review. We''ll message you here as soon as it''s checked.',
      jsonb_build_object('k', 'verification', 'stage', 'pending', 'request', open_one.id));
    return;
  end if;
  if not private.verification_open() then
    perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    return;
  end if;

  select coalesce(s.data ->> 'currency', 'NPR'), coalesce(s.data ->> 'payment_method', 'eSewa')
    into curr, method
  from private.relay_settings s limit 1;

  request := open_one.id;
  if request is null then
    insert into private.relay_verifications (user_id, fee, currency, plan_months)
      values (uid, plan_fee, curr, months)
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request, jsonb_build_object('planMonths', months, 'fee', plan_fee));
  else
    update private.relay_verifications v
       set plan_months = months,
           fee = plan_fee,
           currency = curr
     where v.id = request;
  end if;

  perform private.relay_say(
    uid,
    private.relay_text('verify_intro') ||
      E'\n\nSelected plan: ' || private.relay_plan_label(months) ||
      E'\nAmount: ' || curr || ' ' || plan_fee::text || ' via ' || method || '.',
    private.relay_payment_card(request, case when open_one.status = 'needs_more' then 'more' else 'payment' end)
  );
end $$;

create or replace function private.relay_start_paid_verification(uid uuid) returns void
language sql security definer set search_path = '' as $$
  select private.relay_start_paid_verification_plan(uid, 1)
$$;

create or replace function private.relay_verify_plan(p_months int default 1) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.check_rate(uid, 'relay_verify', 10, interval '1 hour');
  perform private.relay_start_paid_verification_plan(uid, p_months);
end $$;

create or replace function public.relay_verify_plan(p_months int default 1) returns void
language sql security invoker set search_path = '' as $$
  select private.relay_verify_plan(p_months)
$$;

grant execute on function private.relay_verify_plan(int) to authenticated;
grant execute on function public.relay_verify_plan(int) to authenticated;

-- Update relay_answer to recognize 1 month / 3 months / 1 year plan shortcuts too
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
end $$;
