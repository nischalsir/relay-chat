-- Relay v62: Security, privacy, data-integrity, and Relay AI SQL fixes.
-- Backwards-compatible forward migration (preserves all existing RPC names & signatures).

-- 1. Close unilateral force-befriend bypass in private.accept_request -------------------------------------------
create or replace function private.accept_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  other uuid := private.other_member(conversation, uid);
  was_friend boolean := false;
  me_row private.conversation_members;
begin
  if other is not null and private.is_blocked_between(uid, other) then
    raise exception 'blocked';
  end if;

  select m.* into me_row
    from private.conversation_members m
   where m.conversation_id = conversation and m.user_id = uid
   for update;
  if not found then raise exception 'not_found'; end if;

  if other is not null then
    was_friend := private.are_friends(uid, other);
    -- Only someone with a pending unaccepted request (or an already-established friendship retrying) may accept.
    -- The sender of a request already has accepted = true and cannot accept on the recipient's behalf.
    if me_row.accepted and not was_friend then
      raise exception 'not_allowed';
    end if;
  end if;

  update private.conversation_members m
     set accepted = true, declined = false
   where m.conversation_id = conversation and m.user_id = uid;

  if other is not null then
    if not me_row.accepted then
      perform private.befriend(uid, other);
      if not was_friend then
        perform private.queue_friend_push(uid, other, 'accepted');
      end if;
    end if;
  else
    perform private.hint(conversation, 'receipt', 0);
  end if;
end $$;

-- 2. Fix nonexistent column names from v57 in relay_answer & relay_ai_facts, and remove stale free-trial text ---
update private.relay_faq
   set answer = 'Relay Verified is activated instantly with Relay Stars — no screenshot needed! Open Settings → Relay Verified and pick 1 month (100 ★), 3 months (250 ★), or 1 year (850 ★).'
 where question = 'How do I verify my account?';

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
    perform private.relay_say(
      uid,
      E'Free Verified trials are no longer offered.\n\n' ||
      E'You can activate or extend Relay Verified instantly with Relay Stars in Settings → Relay Verified:\n' ||
      E'• 1 month — 100 ★\n• 3 months — 250 ★\n• 1 year — 850 ★\n\n' ||
      'Your current balance: ' || bal || ' ★.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Buy stars', 'My star balance', 'Verification status'))
    );
  elsif wants_buy_stars then
    select string_agg('• ' || sp.stars || ' ★ — ' || sp.currency || ' ' || sp.price_amount || case when sp.badge is not null then ' (' || sp.badge || ')' else '' end, E'\n' order by sp.position)
      into packs_text
      from private.star_packs sp
     where sp.active = true;

    msg_text := E'Relay Star Packs:\n' || coalesce(packs_text, E'• 50 ★ — NPR 75\n• 100 ★ — NPR 140\n• 250 ★ — NPR 330\n• 500 ★ — NPR 625\n• 1,000 ★ — NPR 1,200\n• 2,500 ★ — NPR 2,900\n• 5,000 ★ — NPR 5,500') ||
      E'\n\nHow to buy:\n1. Open Settings → Relay Stars → Buy Stars.\n2. Pick a pack to create your order here in Relay chat.\n3. Pay via eSewa and upload your payment screenshot right here.\n\nYour current balance: ' || bal || ' ★.';
    if open_topup.id is not null then
      msg_text := msg_text || E'\n\nYou already have an open top-up for ' || open_topup.stars || ' ★ (' || open_topup.currency || ' ' || open_topup.amount || ') — status: ' || replace(open_topup.status, '_', ' ') || '.';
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
      msg_text := msg_text || E'\n• Open top-up: ' || open_topup.stars || ' ★ (' || open_topup.currency || ' ' || open_topup.amount || ') — ' || replace(open_topup.status, '_', ' ') || '.';
    end if;
    if open_wd.id is not null then
      msg_text := msg_text || E'\n• Pending eSewa withdrawal: ' || open_wd.stars || ' ★ (Net payout ' || open_wd.currency || ' ' || open_wd.net_amount || ') — processing.';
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
      msg_text := msg_text || E'\n\nYou have a pending eSewa withdrawal for ' || open_wd.stars || ' ★ (Net payout ' || open_wd.currency || ' ' || open_wd.net_amount || '). The Relay team will send your payout & bill soon!';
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
      msg_text := E'Relay Verified is activated instantly with Relay Stars — no receipt upload needed!\n\n' ||
        E'Plans:\n• 1 month — 100 ★\n• 3 months — 250 ★\n• 1 year — 850 ★\n\n' ||
        E'Open Settings → Relay Verified to activate instantly.\n' ||
        'Your current balance: ' || bal || ' ★.';
      perform private.relay_say(
        uid,
        msg_text,
        jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Buy stars', 'My star balance', 'Verification status'))
      );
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
    'priceNpr', sp.price_amount,
    'label', sp.title,
    'badge', sp.badge
  ) order by sp.position), '[]'::jsonb)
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
      'amountNpr', open_topup.amount,
      'reason', open_topup.reason
    ) end,
    'openWithdrawal', case when open_wd.id is null then null else jsonb_build_object(
      'status', open_wd.status,
      'stars', open_wd.stars,
      'netNpr', open_wd.net_amount,
      'txFeeNpr', open_wd.tx_fee,
      'taxNpr', open_wd.tax_amount,
      'platformFeeNpr', open_wd.platform_fee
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
      'onTrial', false,
      'trialUsed', true,
      'lastPaidOn', paid.decided_at,
      'lastPaidAmount', paid.fee,
      'joined', prof.created_at,
      'friends', (select count(*) from private.friends f where f.a = p_user_id or f.b = p_user_id)
    )
  );
end $$;

-- 3. Prevent in-place pack/plan mutation after receipt upload on star_topups & relay_verifications --------------
create or replace function private.start_star_topup(p_pack_id text)
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  pk private.star_packs;
  open_one private.star_topups;
  topup_id uuid;
  out_status text := 'awaiting_payment';
  method text;
  chat_id uuid;
  has_receipt boolean := false;
begin
  perform private.check_rate(uid, 'star_topup_start', 10, interval '1 hour');
  select * into pk from private.star_packs where id = p_pack_id and active;
  if pk.id is null then raise exception 'invalid_pack'; end if;

  select coalesce(s.data ->> 'payment_method', 'eSewa') into method from private.relay_settings s limit 1;
  chat_id := private.relay_chat(uid);

  select * into open_one from private.star_topups
    where user_id = uid and status in ('awaiting_payment', 'pending', 'needs_more')
    for update;

  if open_one.id is not null and open_one.status = 'pending' then
    perform private.relay_say(
      uid,
      'Your Star top-up receipt (' || open_one.stars || ' ★) is already under review. We''ll add your Stars as soon as the Relay team verifies your payment.',
      jsonb_build_object('k', 'topup', 'stage', 'pending', 'request', open_one.id, 'stars', open_one.stars)
    );
    return jsonb_build_object('topupId', open_one.id, 'conversationId', chat_id, 'status', open_one.status);
  end if;

  if open_one.id is not null then
    select exists (select 1 from private.star_topup_receipts r where r.topup_id = open_one.id) into has_receipt;
  end if;

  if open_one.id is null then
    insert into private.star_topups (user_id, pack_id, stars, amount, currency, status)
      values (uid, pk.id, pk.stars, pk.price_amount, pk.currency, 'awaiting_payment')
      returning id into topup_id;
    perform private.relay_log(uid, 'star_topup_started', uid, topup_id,
      jsonb_build_object('packId', pk.id, 'stars', pk.stars, 'amount', pk.price_amount, 'currency', pk.currency));
  elsif has_receipt and (open_one.pack_id is distinct from pk.id or open_one.stars <> pk.stars or open_one.amount <> pk.price_amount) then
    -- Never mutate a top-up that already has receipts attached; cancel it and open a fresh unpaid request.
    update private.star_topups set status = 'cancelled', decided_at = now() where id = open_one.id;
    insert into private.star_topups (user_id, pack_id, stars, amount, currency, status)
      values (uid, pk.id, pk.stars, pk.price_amount, pk.currency, 'awaiting_payment')
      returning id into topup_id;
    perform private.relay_log(uid, 'star_topup_started', uid, topup_id,
      jsonb_build_object('packId', pk.id, 'stars', pk.stars, 'amount', pk.price_amount, 'currency', pk.currency, 'replaced', open_one.id));
  else
    topup_id := open_one.id;
    out_status := open_one.status;
    if not has_receipt then
      update private.star_topups
         set pack_id = pk.id, stars = pk.stars, amount = pk.price_amount, currency = pk.currency
       where id = topup_id;
    end if;
  end if;

  perform private.relay_say(
    uid,
    'Buy ' || pk.stars::text || ' ★ Stars (' || pk.title || ' Pack)' ||
      E'\nAmount: ' || pk.currency || ' ' || pk.price_amount::text || ' via ' || method ||
      E'\n\nPay using the QR code below, then tap Upload receipt to send your payment screenshot. Stars are added only after our team verifies your payment.',
    private.star_topup_card(topup_id, case when out_status = 'needs_more' then 'more' else 'payment' end)
  );

  return jsonb_build_object('topupId', topup_id, 'conversationId', chat_id, 'status', out_status);
end $$;

create or replace function private.admin_decide_star_topup(p_topup_id uuid, p_decision text, p_reason text)
 returns void
 language plpgsql security definer set search_path = ''
as $$
declare
  admin_id uuid := private.require_relay_admin();
  t private.star_topups;
  w private.star_wallets;
  said text := nullif(btrim(coalesce(p_reason, '')), '');
  new_bal bigint;
begin
  if p_decision not in ('approve', 'reject', 'more') then raise exception 'invalid_decision'; end if;
  if p_decision <> 'approve' and said is null then raise exception 'reason_needed'; end if;
  if char_length(coalesce(said, '')) > 500 then raise exception 'invalid_text'; end if;

  select * into t from private.star_topups where id = p_topup_id for update;
  if t.id is null then raise exception 'not_found'; end if;
  if t.status not in ('pending', 'needs_more', 'awaiting_payment') then raise exception 'already_decided'; end if;
  if p_decision = 'approve' then
    if t.status <> 'pending' then raise exception 'no_receipt'; end if;
    if not exists (select 1 from private.star_topup_receipts r where r.topup_id = p_topup_id) then
      raise exception 'no_receipt';
    end if;
  end if;

  update private.star_topups
     set status = case p_decision when 'approve' then 'approved' when 'reject' then 'rejected' else 'needs_more' end,
         decided_at = case when p_decision = 'more' then null else now() end,
         decided_by = admin_id,
         reason = said
   where id = p_topup_id;

  if p_decision = 'approve' then
    insert into private.star_wallets (user_id) values (t.user_id) on conflict (user_id) do nothing;
    select * into w from private.star_wallets where user_id = t.user_id for update;
    new_bal := w.balance + t.stars;
    update private.star_wallets
       set balance = new_bal, total_earned = total_earned + t.stars, updated_at = now()
     where user_id = t.user_id;
    insert into private.star_transactions (user_id, kind, delta, balance_after, note, ref_id)
      values (t.user_id, 'topup', t.stars, new_bal, 'Purchased ' || t.stars::text || ' Stars (' || t.currency || ' ' || t.amount::text || ')', t.id);
    perform private.relay_log(admin_id, 'star_topup_approved', t.user_id, t.id,
      jsonb_build_object('stars', t.stars, 'amount', t.amount, 'balanceAfter', new_bal));
    perform private.relay_say(
      t.user_id,
      'Payment verified! ✨ ' || t.stars::text || ' ★ Stars have been added to your Relay Wallet. New balance: ' || new_bal::text || ' ★.',
      jsonb_build_object('k', 'topup', 'stage', 'approved', 'request', t.id, 'stars', t.stars)
    );
  elsif p_decision = 'reject' then
    perform private.relay_log(admin_id, 'star_topup_rejected', t.user_id, t.id, jsonb_build_object('reason', said, 'stars', t.stars));
    perform private.relay_say(
      t.user_id,
      'Your Star top-up request (' || t.stars::text || ' ★) wasn''t approved.' || E'\nReason: ' || said,
      jsonb_build_object('k', 'topup', 'stage', 'rejected', 'request', t.id, 'stars', t.stars, 'reason', said)
    );
  else
    perform private.relay_log(admin_id, 'star_topup_more', t.user_id, t.id, jsonb_build_object('reason', said, 'stars', t.stars));
    perform private.relay_say(
      t.user_id,
      'We need a little more to verify your payment for ' || t.stars::text || ' ★ Stars: ' || said || E'\nPlease upload another clear receipt below.',
      private.star_topup_card(t.id, 'more') || jsonb_build_object('reason', said)
    );
  end if;
end $$;

create or replace function private.relay_start_paid_verification_plan(uid uuid, p_months int default 1) returns void
language plpgsql security definer set search_path = '' as $$
declare
  months int := case when p_months in (1, 3, 12) then p_months else 1 end;
  open_one private.relay_verifications;
  request uuid;
  out_status text := 'awaiting_payment';
  plan_fee numeric := private.relay_plan_fee(months);
  curr text;
  method text;
  has_receipt boolean := false;
begin
  select v.* into open_one from private.relay_verifications v
    where v.user_id = uid and v.status in ('awaiting_payment', 'pending', 'needs_more')
    for update;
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

  if open_one.id is not null then
    select exists (select 1 from private.relay_receipts r where r.request_id = open_one.id) into has_receipt;
  end if;

  request := open_one.id;
  if request is null then
    insert into private.relay_verifications (user_id, fee, currency, plan_months)
      values (uid, plan_fee, curr, months)
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request, jsonb_build_object('planMonths', months, 'fee', plan_fee));
  elsif has_receipt and (coalesce(open_one.plan_months, 1) <> months or open_one.fee is distinct from plan_fee) then
    update private.relay_verifications v set status = 'rejected', decided_at = now(), reason = 'Replaced by new plan'
     where v.id = request;
    insert into private.relay_verifications (user_id, fee, currency, plan_months)
      values (uid, plan_fee, curr, months)
      returning id into request;
    perform private.relay_log(null, 'verification_started', uid, request, jsonb_build_object('planMonths', months, 'fee', plan_fee, 'replaced', open_one.id));
  else
    out_status := open_one.status;
    if not has_receipt then
      update private.relay_verifications v
         set plan_months = months,
             fee = plan_fee,
             currency = curr
       where v.id = request;
    end if;
  end if;

  perform private.relay_say(
    uid,
    private.relay_text('verify_intro') ||
      E'\n\nSelected plan: ' || private.relay_plan_label(months) ||
      E'\nAmount: ' || curr || ' ' || plan_fee::text || ' via ' || method || '.',
    private.relay_payment_card(request, case when out_status = 'needs_more' then 'more' else 'payment' end)
  );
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
  if decision = 'approve' then
    if v.status <> 'pending' then raise exception 'no_receipt'; end if;
    if not exists (select 1 from private.relay_receipts r where r.request_id = request) then
      raise exception 'no_receipt';
    end if;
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

-- 4. Allow v47 resilient Close Friends stories (group conversations with close_story_of set) --------------------
create or replace function private.groups_encrypted_only() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.type not in ('encrypted', 'notice')
      and exists (
        select 1 from private.conversations c
         where c.id = new.conversation_id
           and c.type = 'group'
           and c.close_story_of is null
      ) then
    raise exception 'encrypted_only';
  end if;
  return new;
end $$;

-- 5. Enforce declined & left_seq in private.search_messages -----------------------------------------------------
create or replace function private.search_messages(conversation uuid, words text) returns setof public.message_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted text := btrim(coalesce(words, ''));
  member_declined boolean;
  member_left bigint;
begin
  select cm.declined, cm.left_seq into member_declined, member_left
    from private.conversation_members cm
   where cm.conversation_id = conversation and cm.user_id = uid;
  if not found or member_declined then raise exception 'not_found'; end if;
  if char_length(wanted) < 2 or char_length(wanted) > 100 then raise exception 'invalid_text'; end if;
  return query select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and m.deleted_at is null
      and m.seq <= coalesce(member_left, m.seq)
      and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      and (m.text ilike '%' || replace(replace(replace(wanted, '\', '\\'), '%', '\%'), '_', '\_') || '%'
        or (m.type = 'file' and m.media ->> 'file_name' ilike '%' || replace(replace(replace(wanted, '\', '\\'), '%', '\%'), '_', '\_') || '%'))
    order by m.seq desc limit 50;
end $$;

-- 6. Enforce active membership & friendship in private.can_see_presence -----------------------------------------
create or replace function private.can_see_presence(viewer uuid, target uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
      select 1 from private.conversation_members x
      join private.conversation_members y on y.conversation_id = x.conversation_id
      join private.conversations c on c.id = x.conversation_id
      where x.user_id = viewer and y.user_id = target
        and x.left_seq is null and y.left_seq is null
        and not x.declined and not y.declined
        and y.accepted
        and (c.type <> 'direct' or private.are_friends(viewer, target)))
    and not private.is_blocked_between(viewer, target)
    and coalesce((select s.share_last_seen from public.user_settings s where s.user_id = target), false)
$$;

-- 7. Enforce left_seq in private.can_read_media -----------------------------------------------------------------
create or replace function private.can_read_media(object_name text)
returns boolean
language sql
stable
security definer
set search_path to ''
as $function$
  select exists (
    select 1 from private.conversation_members cm
    where cm.conversation_id = private.media_conversation(object_name)
      and cm.user_id = (select auth.uid())
      and not cm.declined
      and (
        (
          split_part(object_name, '/', 2) = (select auth.uid())::text
          and cm.left_seq is null
          and not exists (
            select 1 from private.messages s
            where s.id = split_part(object_name, '/', 3)::uuid
              and s.media ->> 'once' = 'true'
          )
        )
        or exists (
          select 1 from private.messages m
          where m.id = split_part(object_name, '/', 3)::uuid
            and m.conversation_id = cm.conversation_id
            and m.deleted_at is null
            and m.seq <= coalesce(cm.left_seq, m.seq)
            and not coalesce(m.media ->> 'once' = 'true' and m.sender_id = (select auth.uid()), false)
            and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name or m.preview ->> 'image_path' = object_name)
        )
      )
  )
$function$;

-- 8. Restrict covers storage bucket RLS (block-aware & active profile) ------------------------------------------
create or replace function private.can_read_cover(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  owner_text text := split_part(coalesce(object_name, ''), '/', 1);
  owner_id uuid;
  uid uuid := (select auth.uid());
begin
  if uid is null then return false; end if;
  if owner_text !~* '^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$' then return false; end if;
  owner_id := owner_text::uuid;
  if owner_id = uid then return true; end if;
  return exists (select 1 from public.profiles p where p.id = owner_id)
    and not private.is_blocked_between(uid, owner_id);
end $$;

revoke all on function private.can_read_cover(text) from public, anon;
grant execute on function private.can_read_cover(text) to authenticated;

drop policy if exists "read covers" on storage.objects;
create policy "read covers" on storage.objects for select to authenticated
  using (bucket_id = 'covers' and private.can_read_cover(name));

-- 9. Fix admin account deletion FK on star_topups.decided_by & star_withdrawals.decided_by ----------------------
alter table private.star_topups drop constraint if exists star_topups_decided_by_fkey;
alter table private.star_topups
  add constraint star_topups_decided_by_fkey foreign key (decided_by) references public.profiles(id) on delete set null;

alter table private.star_withdrawals drop constraint if exists star_withdrawals_decided_by_fkey;
alter table private.star_withdrawals
  add constraint star_withdrawals_decided_by_fkey foreign key (decided_by) references public.profiles(id) on delete set null;

-- 10. Exempt stories from premature R2 retirement in private.settle_files ---------------------------------------
create or replace function private.settle_files(message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  m private.messages;
begin
  select x.* into m from private.messages x where x.id = message;
  if not found or m.files_gone_at is not null or m.deleted_at is not null or m.media ->> 'path' is null
    or m.media ->> 'once' = 'true' then return; end if;
  -- Stories stay downloadable for their full 24h lifetime (so re-logins and new friends can view them).
  if exists (select 1 from private.conversations c where c.id = m.conversation_id and (c.type = 'story' or c.close_story_of is not null)) then
    return;
  end if;
  if exists (select 1 from private.media_recipients r where r.message_id = message) then
    if exists (select 1 from private.media_recipients r where r.message_id = message
        and not exists (select 1 from private.media_receipts x
          where x.message_id = r.message_id and x.user_id = r.user_id and x.device_id = r.device_id)) then return; end if;
  elsif exists (select 1 from private.conversation_members c where c.conversation_id = m.conversation_id and c.user_id <> m.sender_id
      and not exists (select 1 from private.media_receipts x where x.message_id = message and x.user_id = c.user_id)) then
    return;
  end if;
  perform private.retire_files(message, true);
end $$;

-- 11. Preserve from_device when editing an encrypted message from a secondary device ----------------------------
create or replace function private.envelope_from_sender() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_setting('relay.keep_from_device', true) = 'on' then
    return new;
  end if;
  if new.body is distinct from old.body and new.from_device is not distinct from old.from_device then
    new.from_device := null;
  end if;
  return new;
end $$;

create or replace function private.edit_encrypted(message uuid, device integer, envelopes jsonb)
 returns public.message_card
 language plpgsql security definer set search_path = ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
  editor_from int;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_envelopes(m.conversation_id, uid, device, envelopes);
  change := private.next_change(m.conversation_id);
  update private.messages x set edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'encrypted' and x.sent_at > now() - private.edit_window(uid)
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  editor_from := nullif(device, m.sender_device);
  perform set_config('relay.keep_from_device', 'on', true);
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body, from_device)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body', editor_from
    from jsonb_array_elements(envelopes) e
    on conflict (message_id, user_id, device_id) do update
      set kind = excluded.kind, body = excluded.body, from_device = excluded.from_device;
  perform set_config('relay.keep_from_device', 'off', true);
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

-- 12. Prevent left group members from rewriting change_seq across active group messages in clear_chat -----------
create or replace function private.clear_chat(conversation uuid, remove boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
  me_left bigint;
begin
  select cm.left_seq into me_left
    from private.conversation_members cm
   where cm.conversation_id = conversation and cm.user_id = uid;
  if not found then raise exception 'not_found'; end if;

  insert into private.hidden_messages (user_id, message_id)
    select uid, m.id from private.messages m
     where m.conversation_id = conversation
       and m.seq <= coalesce(me_left, m.seq)
    on conflict do nothing;
  delete from private.starred s where s.user_id = uid
    and s.message_id in (select m.id from private.messages m where m.conversation_id = conversation);
  update private.conversations c set change_counter = c.change_counter + 1
    where c.id = conversation returning c.change_counter into change;
  -- Only active members bump shared message change_seq; ex-members only clear their own view.
  if me_left is null then
    update private.messages m set change_seq = change where m.conversation_id = conversation;
  end if;
  update private.conversation_members me set removed = coalesce(remove, false), pinned = case when remove then false else me.pinned end
    where me.conversation_id = conversation and me.user_id = uid;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', change), 'message', concat('user:', uid), true);
end $$;

-- 13. Restrict pin_message & can_add_media on story conversations to the story owner ----------------------------
create or replace function private.pin_message(conversation uuid, message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  if exists (
    select 1 from private.conversations c
     where c.id = conversation
       and (c.type = 'story' or c.close_story_of is not null)
       and coalesce(c.close_story_of, c.created_by) <> uid
  ) then
    raise exception 'not_allowed';
  end if;
  perform private.check_can_reach(conversation, uid);
  if message is not null and not exists (
      select 1 from private.messages m where m.id = message and m.conversation_id = conversation and m.deleted_at is null) then
    raise exception 'not_found';
  end if;
  perform private.next_change(conversation);
  update private.conversations c set pinned_message_id = message where c.id = conversation;
  perform private.hint(conversation, 'receipt', 0);
end $$;

create or replace function private.can_add_media(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  conversation uuid := private.media_conversation(object_name);
  uid uuid := (select auth.uid());
  file_part text := split_part(coalesce(object_name, ''), '/', 4);
begin
  if conversation is null or uid is null or split_part(object_name, '/', 2) <> uid::text
    or file_part in ('', '.', '..')
    or not private.is_member(conversation, uid) then return false; end if;
  if exists (
    select 1 from private.conversations c
     where c.id = conversation
       and (c.type = 'story' or c.close_story_of is not null)
       and coalesce(c.close_story_of, c.created_by) <> uid
  ) then
    return false;
  end if;
  perform private.check_can_reach(conversation, uid);
  return private.all_accepted(conversation);
exception when others then
  return false;
end $$;

-- 14. Fix LIMIT 100 placement inside subquery for admin_star_topups & admin_star_withdrawals --------------------
create or replace function private.admin_star_topups(p_status text default 'pending')
 returns jsonb
 language plpgsql stable security definer set search_path = ''
as $$
declare
  _admin uuid := private.require_relay_admin();
  filt text := nullif(btrim(coalesce(p_status, '')), '');
begin
  return coalesce((
    select jsonb_agg(row_json order by sort_ts desc)
    from (
      select
        coalesce(t.submitted_at, t.created_at) as sort_ts,
        jsonb_build_object(
          'id', t.id,
          'packId', t.pack_id,
          'stars', t.stars,
          'amount', t.amount,
          'currency', t.currency,
          'status', t.status,
          'reason', t.reason,
          'created', t.created_at,
          'submitted', t.submitted_at,
          'decided', t.decided_at,
          'user', p.id,
          'username', coalesce(p.username, ''),
          'name', coalesce(nullif(p.display_name, ''), p.username, ''),
          'avatar', p.avatar_path,
          'verified', (p.verified_at is not null and (p.verified_until is null or p.verified_until > now())),
          'receipts', coalesce((
            select jsonb_agg(jsonb_build_object(
              'path', r.path, 'transaction', r.transaction_id, 'amount', r.amount, 'note', r.note, 'at', r.created_at
            ) order by r.created_at desc)
            from private.star_topup_receipts r where r.topup_id = t.id
          ), '[]'::jsonb)
        ) as row_json
      from private.star_topups t
      join public.profiles p on p.id = t.user_id
      where filt is null or filt = 'all' or t.status = filt
      order by coalesce(t.submitted_at, t.created_at) desc
      limit 100
    ) sub
  ), '[]'::jsonb);
end $$;

create or replace function private.admin_star_withdrawals(p_status text default 'pending')
 returns jsonb
 language plpgsql stable security definer set search_path = ''
as $$
declare
  _admin uuid := private.require_relay_admin();
  filt text := nullif(btrim(coalesce(p_status, '')), '');
begin
  return coalesce((
    select jsonb_agg(row_json order by sort_ts desc)
    from (
      select
        wd.created_at as sort_ts,
        jsonb_build_object(
          'id', wd.id,
          'stars', wd.stars,
          'method', wd.method,
          'qrPath', wd.qr_path,
          'esewaNote', wd.esewa_note,
          'grossAmount', wd.gross_amount,
          'txFee', wd.tx_fee,
          'taxAmount', wd.tax_amount,
          'platformFee', wd.platform_fee,
          'netAmount', wd.net_amount,
          'currency', wd.currency,
          'status', wd.status,
          'billNo', wd.bill_no,
          'esewaRef', wd.esewa_ref,
          'reason', wd.reason,
          'created', wd.created_at,
          'decided', wd.decided_at,
          'user', p.id,
          'username', coalesce(p.username, ''),
          'name', coalesce(nullif(p.display_name, ''), p.username, ''),
          'avatar', p.avatar_path,
          'verified', (p.verified_at is not null and (p.verified_until is null or p.verified_until > now()))
        ) as row_json
      from private.star_withdrawals wd
      join public.profiles p on p.id = wd.user_id
      where filt is null or filt = 'all' or wd.status = filt
      order by wd.created_at desc
      limit 100
    ) sub
  ), '[]'::jsonb);
end $$;

-- 15. Fix idempotent retry txId in private.send_star_gift -------------------------------------------------------
create or replace function private.send_star_gift(
  p_recipient uuid, p_gift_id text, p_conversation uuid, p_note text, p_tx_id uuid
) returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  g private.gift_catalog;
  sender_w private.star_wallets;
  recip_w private.star_wallets;
  existing private.star_transactions;
  clean_note text := nullif(left(btrim(coalesce(p_note, '')), 120), '');
  new_sender_bal bigint;
  new_recip_bal bigint;
  group_ref uuid := gen_random_uuid();
begin
  if p_recipient is null or p_gift_id is null or p_conversation is null or p_tx_id is null then
    raise exception 'invalid_input';
  end if;
  if p_recipient = uid or p_recipient = private.relay_id() then
    raise exception 'not_allowed';
  end if;
  if private.is_blocked_between(uid, p_recipient) then
    raise exception 'blocked';
  end if;
  if not exists (
    select 1 from private.conversation_members m1
    join private.conversation_members m2 on m2.conversation_id = m1.conversation_id
    where m1.conversation_id = p_conversation and m1.user_id = uid and m2.user_id = p_recipient
      and m1.left_seq is null and m2.left_seq is null and not m1.declined and not m2.declined
  ) then
    raise exception 'not_allowed';
  end if;

  select * into g from private.gift_catalog where id = p_gift_id and active;
  if g.id is null then raise exception 'invalid_gift'; end if;

  perform private.check_rate(uid, 'star_gift', 30, interval '1 hour');

  insert into private.star_wallets (user_id) values (uid), (p_recipient) on conflict (user_id) do nothing;

  perform 1 from private.star_wallets where user_id in (uid, p_recipient) order by user_id asc for update;
  select * into sender_w from private.star_wallets where user_id = uid;
  select * into recip_w from private.star_wallets where user_id = p_recipient;

  select * into existing from private.star_transactions where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    return jsonb_build_object(
      'txId', coalesce(existing.ref_id, existing.id),
      'giftId', g.id,
      'giftName', g.name,
      'giftEmoji', g.emoji,
      'stars', g.stars,
      'accentHex', g.accent_hex,
      'balance', sender_w.balance
    );
  end if;

  if sender_w.last_debit_at is not null and now() - sender_w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  if sender_w.balance < g.stars then
    raise exception 'insufficient_stars';
  end if;

  new_sender_bal := sender_w.balance - g.stars;
  new_recip_bal := recip_w.balance + g.stars;

  update private.star_wallets
     set balance = new_sender_bal,
         total_spent = total_spent + g.stars,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_recip_bal,
         total_earned = total_earned + g.stars,
         updated_at = now()
   where user_id = p_recipient;

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id, client_tx_id
  ) values (
    uid, p_recipient, 'gift_sent', -g.stars, new_sender_bal, g.id, g.name, g.emoji, clean_note, group_ref, p_tx_id
  );

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id
  ) values (
    p_recipient, uid, 'gift_received', g.stars, new_recip_bal, g.id, g.name, g.emoji, clean_note, group_ref
  );

  return jsonb_build_object(
    'txId', group_ref,
    'giftId', g.id,
    'giftName', g.name,
    'giftEmoji', g.emoji,
    'stars', g.stars,
    'accentHex', g.accent_hex,
    'balance', new_sender_bal
  );
end $$;

-- 16. Guard UUID cast in private.can_read_highlight -------------------------------------------------------------
create or replace function private.can_read_highlight(object_name text) returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  owner_text text := split_part(coalesce(object_name, ''), '/', 1);
begin
  if owner_text !~* '^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$' then return false; end if;
  return private.can_see_highlights(owner_text::uuid);
end $$;

-- 17. Exclude blocked users from like_count in private.get_status_notes_v6 --------------------------------------
create or replace function private.get_status_notes_v6()
returns table(
  user_id uuid, text text, audience text,
  song_title text, song_artist text, song_artwork text, song_preview_url text,
  song_start_ms integer, song_clip_duration_ms integer,
  gif_url text, gif_width integer, gif_height integer,
  expires_at timestamptz, updated_at timestamptz,
  liked_by_me boolean, like_count integer, likers uuid[]
)
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  return query
    select
      n.user_id, n.text, n.audience,
      n.song_title, n.song_artist, n.song_artwork, n.song_preview_url,
      n.song_start_ms, n.song_clip_duration_ms,
      n.gif_url, n.gif_width, n.gif_height,
      n.expires_at, n.updated_at,
      exists (
        select 1 from private.note_likes l
        where l.owner_id = n.user_id and l.liker_id = uid and l.note_at = n.updated_at
      ),
      (
        select count(*)::int from private.note_likes l
        where l.owner_id = n.user_id and l.note_at = n.updated_at
          and not private.is_blocked_between(uid, l.liker_id)
      ),
      case when n.user_id = uid then (
        select coalesce(array_agg(l.liker_id order by l.created_at desc), '{}')
        from private.note_likes l
        where l.owner_id = n.user_id and l.note_at = n.updated_at
          and not private.is_blocked_between(uid, l.liker_id)
      ) else '{}'::uuid[] end
    from private.get_status_notes_v5() n;
end $function$;

-- 18. Enable RLS on private.relay_ai_usage for defense in depth -------------------------------------------------
alter table if exists private.relay_ai_usage enable row level security;

-- 19. Distinguish already-finished owner retries from unauthorized upload probes in private.allow_upload --------
create or replace function private.allow_upload(path text, size bigint, mime text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  existing private.uploads;
begin
  if path is null or not private.can_add_media(path) then raise exception 'invalid_media'; end if;
  if size is null or size < 1 then raise exception 'invalid_media'; end if;
  if size > 52428800 then raise exception 'too_large'; end if;
  if mime is null or char_length(mime) not between 1 and 100 then raise exception 'invalid_media'; end if;
  select u.* into existing from private.uploads u where u.path = allow_upload.path;
  -- A finished file is never replaced; signal already_done only to its verified owner with matching size.
  if found and existing.done then
    if existing.user_id = uid and existing.size = allow_upload.size then
      raise exception 'already_done';
    end if;
    raise exception 'invalid_media';
  end if;
  insert into private.uploads as u (path, user_id, size, mime) values (allow_upload.path, uid, allow_upload.size, allow_upload.mime)
    on conflict on constraint uploads_pkey do update set size = excluded.size, mime = excluded.mime, at = now();
end $$;

-- 20. 50-Star mutual invite reward & hardened claim_referral ----------------------------------------------------
alter table private.star_transactions drop constraint if exists star_transactions_kind_check;
alter table private.star_transactions
  add constraint star_transactions_kind_check
  check (kind in ('topup', 'verified', 'gift_sent', 'gift_received', 'admin_grant', 'withdraw', 'withdraw_refund', 'referral_bonus'));

insert into private.relay_faq (question, answer)
select q, a from (values
  ('How do invite rewards work?',
   'Share your invite link from Settings → Invite friends. When a friend joins through your link (or enters your username in Settings → Invites → Who invited you?), both of you automatically receive 50 ★ Stars in your Relay Wallet!')
) as v(q, a)
where not exists (select 1 from private.relay_faq f where f.question = v.q);

create or replace function private.claim_referral(referrer_username text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  raw text := btrim(coalesce(referrer_username, ''));
  clean text;
  ref_uid uuid;
  my_username text;
  existing_ref uuid;
  my_w private.star_wallets;
  ref_w private.star_wallets;
  new_my_bal bigint;
  new_ref_bal bigint;
  reward bigint := 50;
  bonus_ref uuid := gen_random_uuid();
begin
  -- Accept plain username, @username, or pasted invite URL (?ref=... or /u/<user> or relay://add/<user>).
  raw := lower(raw);
  if raw ~ '[?&]ref=' then
    raw := split_part(split_part(split_part(raw, 'ref=', 2), '&', 1), '#', 1);
  elsif raw ~ '/u/' then
    raw := split_part(split_part(split_part(raw, '/u/', 2), '?', 1), '/', 1);
  elsif raw ~ '^relay://add/' then
    raw := split_part(split_part(substring(raw from 13), '?', 1), '/', 1);
  end if;
  clean := ltrim(btrim(raw), '@');
  if clean = '' or clean !~ '^[a-z0-9_]{3,20}$' then
    raise exception 'invalid_username';
  end if;

  select p.id into ref_uid from public.profiles p where p.username = clean;
  if ref_uid is null then raise exception 'not_found'; end if;
  if ref_uid = uid or ref_uid = private.relay_id() then raise exception 'not_allowed'; end if;
  if private.is_blocked_between(uid, ref_uid) then raise exception 'blocked'; end if;

  -- Serialize per-user referral claims so concurrent retries cannot double-credit.
  perform pg_advisory_xact_lock(hashtextextended('referral:' || uid::text, 0));

  select r.referrer_id into existing_ref from private.referrals r where r.referred_id = uid;
  if existing_ref is not null then
    raise exception 'already_claimed';
  end if;

  -- Prevent circular mutual-invite farming (A invites B and B invites A).
  if exists (select 1 from private.referrals r where r.referred_id = ref_uid and r.referrer_id = uid) then
    raise exception 'not_allowed';
  end if;

  -- Cap daily invite rewards per referrer to prevent automated fake-account farming.
  perform private.check_rate(ref_uid, 'referral_reward', 20, interval '24 hours');

  insert into private.referrals (referred_id, referrer_id)
  values (uid, ref_uid);

  select coalesce(p.username, 'a friend') into my_username from public.profiles p where p.id = uid;

  insert into private.star_wallets (user_id) values (uid), (ref_uid) on conflict (user_id) do nothing;
  perform 1 from private.star_wallets where user_id in (uid, ref_uid) order by user_id asc for update;
  select * into my_w from private.star_wallets where user_id = uid;
  select * into ref_w from private.star_wallets where user_id = ref_uid;

  new_my_bal := my_w.balance + reward;
  new_ref_bal := ref_w.balance + reward;

  update private.star_wallets
     set balance = new_my_bal, total_earned = total_earned + reward, updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_ref_bal, total_earned = total_earned + reward, updated_at = now()
   where user_id = ref_uid;

  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id)
  values (uid, ref_uid, 'referral_bonus', reward, new_my_bal, 'Joined via @' || clean || '''s invite', bonus_ref);

  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id)
  values (ref_uid, uid, 'referral_bonus', reward, new_ref_bal, '@' || my_username || ' joined via your invite', bonus_ref);

  perform private.relay_log(uid, 'referral_reward', ref_uid, bonus_ref,
    jsonb_build_object('stars', reward, 'referred', uid, 'referrer', ref_uid));

  perform private.relay_say(
    uid,
    'Invite reward! 🎉 You received 50 ★ Stars for joining via @' || clean || '''s invite. New balance: ' || new_my_bal::text || ' ★.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Send gifts'))
  );

  perform private.relay_say(
    ref_uid,
    'Invite reward! 🎉 @' || my_username || ' joined Relay using your invite — you both received 50 ★ Stars! New balance: ' || new_ref_bal::text || ' ★.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Send gifts'))
  );
end $function$;


