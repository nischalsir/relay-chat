-- Relay v57: Update Relay AI facts, Relay Support menu/auto-replies, and FAQ
-- to match Relay Stars Wallet, Star Packs (up to 5,000 ★, no conversion rate),
-- pure-Star Verified (100/250/850 ★), Star Gift Stickers (Stickers -> Stars tab),
-- and eSewa-only Withdrawals + Custom Payout Bill.

update private.relay_faq
   set answer = 'Relay Verified is activated instantly with Relay Stars — no screenshot needed! Open Settings → Relay Verified and pick 1 month (100 ★), 3 months (250 ★), or 1 year (850 ★). First-timers also get a free 1-month trial.'
 where question = 'How do I verify my account?';

update private.relay_faq
   set answer = 'Relay Verified activates instantly the moment you confirm with your Relay Stars! Buying Relay Stars via eSewa takes just a few minutes while the Relay team checks your payment screenshot.'
 where question = 'How long does verification take?';

insert into private.relay_faq (question, answer)
select q, a from (values
  ('How do I buy Relay Stars?',
   'Open Settings → Relay Stars → Buy Stars, pick a pack (50 ★ up to 5,000 ★), pay via eSewa, and upload your payment screenshot right in Relay chat. Once confirmed, Stars appear in your wallet.'),
  ('How do I send a Star Gift in chat?',
   'Open any 1-on-1 chat, tap the Sticker/Emoji button next to the message box, then open the Stars tab. Pick an animated Star Gift Sticker (10 ★ to 1,000 ★) and confirm — Stars move straight from your wallet to your friend''s wallet.'),
  ('How do I withdraw Stars to eSewa?',
   'Open Settings → Relay Stars → Withdraw, pick at least 100 ★, upload your eSewa QR (eSewa only), and review the itemized charges (Transaction fee NPR 10, Tax 5%, Platform fee 10%). After Relay sends the payout, a custom Relay Payout Bill appears in Relay chat and in your Wallet history.')
) as v(q, a)
where not exists (select 1 from private.relay_faq f where f.question = v.q);

create or replace function private.relay_menu(uid uuid)
returns void
language sql
security definer
set search_path = ''
as $$
  select private.relay_say(
    uid,
    E'Hi! I''m Relay AI — ask me anything about Relay, Relay Stars, Star Gifts, Verified or eSewa payouts, or pick a shortcut below:',
    jsonb_build_object(
      'k', 'auto',
      'chips', jsonb_build_array('Buy stars', 'My star balance', 'Get verified', 'Withdraw stars', 'Talk to a person')
    )
  )
$$;

create or replace function private.relay_answer(uid uuid, words text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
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
  bal bigint := 0;
  packs_text text;
  open_topup private.star_topups;
  open_wd private.star_withdrawals;
  wants_verify boolean;
  asks_plans boolean;
  wants_buy_stars boolean;
  wants_balance boolean;
  wants_withdraw boolean;
  wants_gifts boolean;
  chips_out jsonb;
  msg_text text;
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

  select coalesce(w.balance, 0) into bal from private.star_wallets w where w.user_id = uid;
  select st.* into open_topup from private.star_topups st
   where st.user_id = uid and st.status in ('awaiting_payment', 'pending', 'needs_more')
   order by st.created_at desc limit 1;
  select sw.* into open_wd from private.star_withdrawals sw
   where sw.user_id = uid and sw.status = 'pending'
   order by sw.created_at desc limit 1;

  wants_verify := q in ('get verified', 'verify', 'verification', 'verify me', 'get verification',
                        'pay for 1 year', 'renew 1 year', '1 year plan', '12 months',
                        'pay for 3 months', 'renew 3 months', '3 months plan', '3 months',
                        'pay for 1 month', 'renew verification', 'renew', 'extend verification', '1 month plan')
    or (q ~ '\m(verify|verified|verification|tick|badge)\M'
        and q ~ '\m(get|want|wanna|apply|request|start|need|become|pay|buy|purchase|subscribe|renew|extend|how do i|how can i)\M'
        and q !~ '\m(mean|means|meaning|what is|whats|why)\M');

  asks_plans := (q ~ '\m(plan|plans|subscription|subscriptions|price|prices|pricing|cost|costs|how much)\M'
        and q ~ '\m(verify|verified|verification|tick|badge)\M')
    or (q ~ '\m(plan|plans|subscription|verify|verified|verification|tick|badge)\M'
        and q !~ '\m(mean|means|meaning|what is|whats|why)\M'
        and private.relay_wanted_months(q) is not null);

  wants_buy_stars := q in ('buy stars', 'buy star', 'top up', 'top up stars', 'add stars', 'get stars', 'star packs', 'stars price', 'star prices')
    or (q ~ '\m(star|stars)\M' and q ~ '\m(buy|purchase|topup|top up|add|pack|packs|price|prices|cost|how much|get)\M'
        and q !~ '\m(withdraw|cashout|cash out|payout|gift|gifts|send|verified|verify)\M');

  wants_balance := q in ('my star balance', 'star balance', 'my stars', 'wallet', 'my wallet', 'stars balance', 'check stars', 'how many stars');

  wants_withdraw := q in ('withdraw stars', 'withdraw', 'esewa withdraw', 'cash out', 'cashout', 'payout', 'withdraw to esewa', 'withdrawal', 'payout status')
    or (q ~ '\m(withdraw|withdrawal|cashout|cash out|payout)\M' and q !~ '\m(what is|mean)\M');

  wants_gifts := q in ('send gift', 'send gifts', 'star gifts', 'star gift', 'gifts', 'how to send gift', 'how to send gifts');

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
      perform private.relay_say(
        uid,
        E'Your free 1-month trial has already been used (or Verified is already active).\n\n' ||
        E'You can activate or extend Relay Verified instantly with Relay Stars in Settings → Relay Verified:\n' ||
        E'• 1 month — 100 ★\n• 3 months — 250 ★\n• 1 year — 850 ★\n\n' ||
        'Your current balance: ' || bal || ' ★.',
        jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Buy stars', 'My star balance', 'Verification status'))
      );
    end if;
  elsif wants_buy_stars then
    select string_agg('• ' || sp.stars || ' ★ — NPR ' || sp.price_npr || case when sp.badge is not null then ' (' || sp.badge || ')' else '' end, E'\n' order by sp.sort_order)
      into packs_text
      from private.star_packs sp
     where sp.active = true;

    msg_text := E'Relay Star Packs:\n' || coalesce(packs_text, E'• 50 ★ — NPR 75\n• 100 ★ — NPR 140\n• 250 ★ — NPR 330\n• 500 ★ — NPR 625\n• 1,000 ★ — NPR 1,200\n• 2,500 ★ — NPR 2,900\n• 5,000 ★ — NPR 5,500') ||
      E'\n\nHow to buy:\n1. Open Settings → Relay Stars → Buy Stars.\n2. Pick a pack to create your order here in Relay chat.\n3. Pay via eSewa and upload your payment screenshot right here.\n\nYour current balance: ' || bal || ' ★.';
    if open_topup.id is not null then
      msg_text := msg_text || E'\n\nYou already have an open top-up for ' || open_topup.stars || ' ★ (NPR ' || open_topup.amount_npr || ') — status: ' || replace(open_topup.status, '_', ' ') || '.';
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Talk to a person'))
    );
  elsif wants_balance then
    msg_text := 'Your Relay Stars balance: ' || bal || ' ★.' ||
      E'\n\nOpen Settings → Relay Stars to view your full wallet history, buy Stars (50 ★ – 5,000 ★), or withdraw to eSewa.';
    if open_topup.id is not null then
      msg_text := msg_text || E'\n• Open top-up: ' || open_topup.stars || ' ★ (NPR ' || open_topup.amount_npr || ') — ' || replace(open_topup.status, '_', ' ') || '.';
    end if;
    if open_wd.id is not null then
      msg_text := msg_text || E'\n• Pending eSewa withdrawal: ' || open_wd.stars || ' ★ (Net payout NPR ' || open_wd.net_npr || ') — processing.';
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Buy stars', 'Withdraw stars', 'Get verified'))
    );
  elsif wants_withdraw then
    msg_text := E'Withdraw Relay Stars to eSewa:\n' ||
      E'1. Open Settings → Relay Stars → Withdraw.\n' ||
      E'2. Choose your Stars amount (minimum 100 ★).\n' ||
      E'3. Upload your eSewa QR code (eSewa only).\n' ||
      E'4. Review the itemized charges (Transaction fee NPR 10, Tax 5%, Platform fee 10%) and confirm.\n\n' ||
      E'Once Relay sends the money to your eSewa QR, a custom Relay Payout Bill appears here in Relay chat and in your Wallet history.\n\n' ||
      'Your current balance: ' || bal || ' ★.';
    if open_wd.id is not null then
      msg_text := msg_text || E'\n\nYou have a pending eSewa withdrawal for ' || open_wd.stars || ' ★ (Net payout NPR ' || open_wd.net_npr || '). The Relay team will send your payout & bill soon!';
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Buy stars', 'Talk to a person'))
    );
  elsif wants_gifts then
    perform private.relay_say(
      uid,
      E'Send animated Star Gift Stickers in any 1-on-1 chat:\n' ||
      E'1. Open a chat with a friend and tap the Sticker/Emoji button next to the message box.\n' ||
      E'2. Open the Stars tab and pick a Star Gift Sticker (10 ★ to 1,000 ★).\n' ||
      E'3. Confirm — Stars move securely from your wallet straight into your friend''s wallet, and both wallets log the gift!\n\n' ||
      'Your current balance: ' || bal || ' ★.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Buy stars', 'My star balance', 'Withdraw stars'))
    );
  elsif wants_verify or asks_plans then
    if not private.relay_feature('verification') then
      perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    else
      select p.* into prof from public.profiles p where p.id = uid;
      msg_text := E'Relay Verified is now activated instantly with Relay Stars — no receipt upload needed!\n\n' ||
        E'Plans:\n• 1 month — 100 ★\n• 3 months — 250 ★\n• 1 year — 850 ★\n\n' ||
        E'Open Settings → Relay Verified to activate instantly.\n' ||
        'Your current balance: ' || bal || ' ★.';
      if prof.id is not null and not coalesce(prof.verification_trial_used, false)
          and not (prof.verified_at is not null and (prof.verified_until is null or prof.verified_until > now())) then
        msg_text := msg_text || E'\n\nFirst time? You can also start a free 1-month trial right now!';
        chips_out := jsonb_build_array('Try free for 1 month', 'Buy stars', 'My star balance');
      else
        chips_out := jsonb_build_array('Buy stars', 'My star balance', 'Verification status');
      end if;
      perform private.relay_say(uid, msg_text, jsonb_build_object('k', 'auto', 'chips', chips_out));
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
end $$;

create or replace function public.relay_ai_facts(p_user_id uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  rel private.relay_releases;
  req private.relay_verifications;
  paid private.relay_verifications;
  prof public.profiles;
  open_topup private.star_topups;
  open_wd private.star_withdrawals;
  star_bal bigint := 0;
  star_packs_json jsonb;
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

  select coalesce(w.balance, 0) into star_bal from private.star_wallets w where w.user_id = p_user_id;
  select coalesce(jsonb_agg(jsonb_build_object(
    'stars', sp.stars,
    'priceNpr', sp.price_npr,
    'label', sp.label,
    'badge', sp.badge
  ) order by sp.sort_order), '[]'::jsonb)
    into star_packs_json
    from private.star_packs sp
   where sp.active = true;

  select st.* into open_topup from private.star_topups st
   where st.user_id = p_user_id and st.status in ('awaiting_payment', 'pending', 'needs_more')
   order by st.created_at desc limit 1;

  select sw.* into open_wd from private.star_withdrawals sw
   where sw.user_id = p_user_id and sw.status = 'pending'
   order by sw.created_at desc limit 1;

  return jsonb_build_object(
    'currency', coalesce((select s.data ->> 'currency' from private.relay_settings s limit 1), 'NPR'),
    'paymentMethod', coalesce((select s.data ->> 'payment_method' from private.relay_settings s limit 1), 'eSewa'),
    'verifiedStarPlans', jsonb_build_array(
      jsonb_build_object('label', '1 month', 'stars', 100),
      jsonb_build_object('label', '3 months', 'stars', 250),
      jsonb_build_object('label', '1 year', 'stars', 850)
    ),
    'starBalance', star_bal,
    'starPacks', star_packs_json,
    'withdrawFees', jsonb_build_object(
      'method', 'eSewa',
      'minStars', 100,
      'txFeeNpr', 10,
      'taxPercent', 5,
      'platformFeePercent', 10
    ),
    'openTopup', case when open_topup.id is null then null else jsonb_build_object(
      'status', open_topup.status,
      'stars', open_topup.stars,
      'amountNpr', open_topup.amount_npr,
      'reason', open_topup.reason
    ) end,
    'openWithdrawal', case when open_wd.id is null then null else jsonb_build_object(
      'status', open_wd.status,
      'stars', open_wd.stars,
      'netNpr', open_wd.net_npr,
      'txFeeNpr', open_wd.tx_fee_npr,
      'taxNpr', open_wd.tax_npr,
      'platformFeeNpr', open_wd.platform_fee_npr
    ) end,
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
end $$;
