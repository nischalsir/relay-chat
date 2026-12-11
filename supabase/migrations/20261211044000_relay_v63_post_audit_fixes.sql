-- Relay v63: Post-audit security, referral anti-farming, story ownership & wallet fixes.

-- 1. Non-withdrawable bonus Stars balance & non-cascading referral history --------------------------------------
alter table private.star_wallets
  add column if not exists bonus_balance bigint not null default 0 check (bonus_balance >= 0);

update private.star_wallets w
   set bonus_balance = least(
     w.balance,
     greatest(
       w.bonus_balance,
       coalesce((
         select sum(t.delta)
           from private.star_transactions t
          where t.user_id = w.user_id
            and t.kind = 'referral_bonus'
            and t.delta > 0
       ), 0)
     )
   );

alter table private.referrals
  alter column referrer_id drop not null;

alter table private.referrals
  drop constraint if exists referrals_referrer_id_fkey;

alter table private.referrals
  add constraint referrals_referrer_id_fkey
  foreign key (referrer_id) references public.profiles(id) on delete set null;

-- Update FAQ to clarify in-app bonus Stars policy.
update private.relay_faq
   set answer = 'Share your invite link from Settings → Invite friends. When a new friend joins through your link (or enters your username in Settings → Invites → Who invited you? within 7 days of joining), both of you automatically receive 50 ★ bonus Stars for Star Gifts and Relay Verified (bonus Stars cannot be withdrawn to eSewa).'
 where question = 'How do invite rewards work?';

-- 2. Hardened 50-Star private.claim_referral (anti-farming, DAG order, rate limit before lookup) ----------------
create or replace function private.claim_referral(referrer_username text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  raw text := btrim(coalesce(referrer_username, ''));
  extracted text;
  clean text;
  my_username text;
  my_created timestamptz;
  ref_uid uuid;
  ref_created timestamptz;
  lock_a uuid;
  lock_b uuid;
  my_w private.star_wallets;
  ref_w private.star_wallets;
  new_my_bal bigint;
  new_ref_bal bigint;
  reward bigint := 50;
  bonus_ref uuid := gen_random_uuid();
begin
  -- Rate-limit caller BEFORE any profile/block lookup to prevent username or block-status enumeration.
  perform private.check_rate(uid, 'claim_referral', 10, interval '1 hour');

  -- Accept plain username, @username, or pasted invite URL (?ref=... or /u/<user> or relay://add/<user>).
  raw := lower(raw);
  if raw ~ '[?&]ref=' then
    extracted := substring(raw from '[?&]ref=([^&#]+)');
    raw := coalesce(extracted, '');
  elsif raw ~ '/u/' then
    raw := split_part(split_part(split_part(split_part(raw, '/u/', 2), '?', 1), '#', 1), '/', 1);
  elsif raw ~ '^relay://add/' then
    raw := split_part(split_part(split_part(substring(raw from 13), '?', 1), '#', 1), '/', 1);
  end if;
  clean := ltrim(btrim(raw), '@');
  if clean = '' or clean !~ '^[a-z0-9_]{3,20}$' then
    raise exception 'invalid_username';
  end if;

  -- Check prior claim & account age window BEFORE querying target profiles.
  perform pg_advisory_xact_lock(hashtextextended('referral:' || uid::text, 0));
  if exists (select 1 from private.referrals r where r.referred_id = uid)
      or exists (
        select 1 from private.star_transactions t
         where t.user_id = uid and t.kind = 'referral_bonus' and t.note like 'Joined via %'
      ) then
    raise exception 'already_claimed';
  end if;

  select coalesce(p.username, 'a friend'), p.created_at
    into my_username, my_created
    from public.profiles p
   where p.id = uid;
  if my_created is null then raise exception 'not_found'; end if;
  if my_created < now() - interval '7 days' then
    raise exception 'invite_window_expired';
  end if;

  select p.id, p.created_at into ref_uid, ref_created
    from public.profiles p
   where p.username = clean;
  if ref_uid is null then raise exception 'not_found'; end if;
  if ref_uid = uid or ref_uid = private.relay_id() then raise exception 'not_allowed'; end if;
  if private.is_blocked_between(uid, ref_uid) then raise exception 'blocked'; end if;

  -- Strict chronological ordering (referrer must predate referred) mathematically eliminates all circular rings.
  if ref_created is null or ref_created >= my_created then
    raise exception 'not_allowed';
  end if;

  -- Acquire canonical sorted pair locks so concurrent cross-claims serialize cleanly.
  lock_a := least(uid, ref_uid);
  lock_b := greatest(uid, ref_uid);
  perform pg_advisory_xact_lock(hashtextextended('referral_pair:' || lock_a::text, 0));
  perform pg_advisory_xact_lock(hashtextextended('referral_pair:' || lock_b::text, 0));

  if exists (select 1 from private.referrals r where r.referred_id = uid) then
    raise exception 'already_claimed';
  end if;
  if exists (select 1 from private.referrals r where r.referred_id = ref_uid and r.referrer_id = uid) then
    raise exception 'not_allowed';
  end if;

  -- Cap daily invite rewards per referrer to prevent fake-account farming.
  perform private.check_rate(ref_uid, 'referral_reward', 20, interval '24 hours');

  insert into private.referrals (referred_id, referrer_id)
  values (uid, ref_uid);

  insert into private.star_wallets (user_id) values (uid), (ref_uid) on conflict (user_id) do nothing;
  perform 1 from private.star_wallets where user_id in (uid, ref_uid) order by user_id asc for update;
  select * into my_w from private.star_wallets where user_id = uid;
  select * into ref_w from private.star_wallets where user_id = ref_uid;

  new_my_bal := my_w.balance + reward;
  new_ref_bal := ref_w.balance + reward;

  update private.star_wallets
     set balance = new_my_bal,
         bonus_balance = bonus_balance + reward,
         total_earned = total_earned + reward,
         updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_ref_bal,
         bonus_balance = bonus_balance + reward,
         total_earned = total_earned + reward,
         updated_at = now()
   where user_id = ref_uid;

  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id)
  values (uid, ref_uid, 'referral_bonus', reward, new_my_bal, 'Joined via @' || clean || '''s invite', bonus_ref);

  insert into private.star_transactions (user_id, counterparty_id, kind, delta, balance_after, note, ref_id)
  values (ref_uid, uid, 'referral_bonus', reward, new_ref_bal, '@' || my_username || ' joined via your invite', bonus_ref);

  perform private.relay_log(uid, 'referral_reward', ref_uid, bonus_ref,
    jsonb_build_object('stars', reward, 'referred', uid, 'referrer', ref_uid));

  perform private.relay_say(
    uid,
    'Invite reward! 🎉 You received 50 ★ bonus Stars for joining via @' || clean || '''s invite. Use them for Star Gifts or Relay Verified! New balance: ' || new_my_bal::text || ' ★.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Send gifts'))
  );

  perform private.relay_say(
    ref_uid,
    'Invite reward! 🎉 @' || my_username || ' joined Relay using your invite — you both received 50 ★ bonus Stars for Star Gifts and Relay Verified! New balance: ' || new_ref_bal::text || ' ★.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Send gifts'))
  );
end $function$;

-- 3. Spend bonus_balance first in buy_verified_with_stars & validate idempotent retry ---------------------------
create or replace function private.buy_verified_with_stars(p_months int, p_tx_id uuid)
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  months int := case when p_months in (1, 3, 12) then p_months else null end;
  cost bigint;
  w private.star_wallets;
  existing private.star_transactions;
  bonus_used bigint;
  new_bal bigint;
  until_ts timestamptz;
  curr text;
  ver_id uuid;
begin
  if months is null or p_tx_id is null then raise exception 'invalid_input'; end if;
  perform private.check_rate(uid, 'star_verified_buy', 10, interval '1 hour');

  cost := private.verified_star_cost(months);

  insert into private.star_wallets (user_id) values (uid) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = uid for update;

  select * into existing from private.star_transactions
    where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    if existing.kind <> 'verified' or abs(existing.delta) <> cost then
      raise exception 'invalid_input';
    end if;
    select p.verified_until into until_ts from public.profiles p where p.id = uid;
    return jsonb_build_object('balance', w.balance, 'cost', abs(existing.delta), 'months', months, 'verifiedUntil', until_ts);
  end if;

  if w.last_debit_at is not null and now() - w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  if w.balance < cost then
    raise exception 'insufficient_stars';
  end if;

  select coalesce(s.data ->> 'currency', 'NPR') into curr from private.relay_settings s limit 1;
  new_bal := w.balance - cost;
  bonus_used := least(w.bonus_balance, cost);

  update private.star_wallets
     set balance = new_bal,
         bonus_balance = greatest(bonus_balance - bonus_used, 0),
         total_spent = total_spent + cost,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  perform private.relay_set_badge(uid, true, months);
  select p.verified_until into until_ts from public.profiles p where p.id = uid;

  insert into private.relay_verifications (user_id, fee, currency, plan_months, status, submitted_at, decided_at, reason)
    values (uid, cost, coalesce(curr, 'NPR'), months, 'approved', now(), now(), 'Paid with ' || cost::text || ' Stars')
    returning id into ver_id;

  insert into private.star_transactions (user_id, kind, delta, balance_after, note, ref_id, client_tx_id)
    values (uid, 'verified', -cost, new_bal, 'Relay Verified · ' || private.relay_plan_label(months), ver_id, p_tx_id);

  perform private.relay_log(uid, 'verified_with_stars', uid, ver_id,
    jsonb_build_object('months', months, 'stars', cost, 'bonusUsed', bonus_used, 'balanceAfter', new_bal));

  perform private.relay_say(
    uid,
    'Congratulations! 🎉 Relay Verified (' || private.relay_plan_label(months) || ') is now active for ' || cost::text || ' ★ Stars' ||
      case when until_ts is not null then ' (active until ' || to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') || ').' else '.' end,
    jsonb_build_object('k', 'verification', 'stage', 'approved', 'request', ver_id, 'planMonths', months)
  );

  return jsonb_build_object('balance', new_bal, 'cost', cost, 'months', months, 'verifiedUntil', until_ts);
end $$;

-- 4. Propagate bonus_balance in send_star_gift (prevent eSewa laundering) & validate idempotent retry -----------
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
  bonus_used bigint;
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
    if existing.kind <> 'gift_sent'
        or existing.counterparty_id is distinct from p_recipient
        or existing.gift_id is distinct from g.id then
      raise exception 'invalid_input';
    end if;
    return jsonb_build_object(
      'txId', coalesce(existing.ref_id, existing.id),
      'giftId', existing.gift_id,
      'giftName', coalesce(existing.gift_name, g.name),
      'giftEmoji', coalesce(existing.gift_emoji, g.emoji),
      'stars', abs(existing.delta),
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

  bonus_used := least(sender_w.bonus_balance, g.stars);
  new_sender_bal := sender_w.balance - g.stars;
  new_recip_bal := recip_w.balance + g.stars;

  update private.star_wallets
     set balance = new_sender_bal,
         bonus_balance = greatest(bonus_balance - bonus_used, 0),
         total_spent = total_spent + g.stars,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_recip_bal,
         bonus_balance = bonus_balance + bonus_used,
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

-- 5. Exclude bonus_balance from eSewa withdrawals & return netAmount on idempotent retry ------------------------
create or replace function private.request_star_withdrawal(
  p_stars bigint, p_qr_path text, p_esewa_note text, p_tx_id uuid
) returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  w private.star_wallets;
  existing private.star_transactions;
  existing_wd private.star_withdrawals;
  obj storage.objects;
  clean_note text := nullif(left(btrim(coalesce(p_esewa_note, '')), 120), '');
  withdrawable bigint;
  gross numeric;
  tx_fee numeric := 10.00;
  tax_amt numeric;
  plat_fee numeric;
  net_amt numeric;
  new_bal bigint;
  wd_id uuid;
  chat_id uuid;
  bill_obj jsonb;
begin
  if p_stars is null or p_stars < 100 or p_stars > 500000 or p_tx_id is null then
    raise exception 'invalid_amount';
  end if;
  if p_qr_path is null or p_qr_path not like uid::text || '/withdraw/%' then
    raise exception 'invalid_file';
  end if;
  select o.* into obj from storage.objects o where o.bucket_id = 'relay-receipts' and o.name = p_qr_path;
  if obj.id is null or obj.owner_id is distinct from uid::text then
    raise exception 'invalid_file';
  end if;
  if coalesce((obj.metadata ->> 'size')::bigint, 0) not between 1 and 5242880
      or coalesce(obj.metadata ->> 'mimetype', '') not in ('image/jpeg', 'image/png', 'image/webp') then
    raise exception 'invalid_file';
  end if;

  perform private.check_rate(uid, 'star_withdraw', 5, interval '1 hour');

  insert into private.star_wallets (user_id) values (uid) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = uid for update;

  select * into existing from private.star_transactions where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    if existing.kind <> 'withdraw' or abs(existing.delta) <> p_stars then
      raise exception 'invalid_input';
    end if;
    select * into existing_wd from private.star_withdrawals where id = existing.ref_id;
    chat_id := private.relay_chat(uid);
    return jsonb_build_object(
      'withdrawalId', existing.ref_id,
      'conversationId', chat_id,
      'balance', w.balance,
      'netAmount', coalesce(existing_wd.net_amount, (existing.bill ->> 'netAmount')::numeric, 0)
    );
  end if;

  if exists (select 1 from private.star_withdrawals sw where sw.user_id = uid and sw.status = 'pending') then
    raise exception 'withdrawal_pending';
  end if;

  if w.last_debit_at is not null and now() - w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  if w.balance < p_stars then
    raise exception 'insufficient_stars';
  end if;

  withdrawable := greatest(w.balance - w.bonus_balance, 0);
  if withdrawable < p_stars then
    raise exception 'bonus_stars_not_withdrawable';
  end if;

  gross := p_stars::numeric;
  tax_amt := round(gross * 0.05, 2);
  plat_fee := round(gross * 0.10, 2);
  net_amt := round(gross - tx_fee - tax_amt - plat_fee, 2);
  if net_amt <= 0 then
    raise exception 'invalid_amount';
  end if;

  new_bal := w.balance - p_stars;
  update private.star_wallets
     set balance = new_bal,
         total_spent = total_spent + p_stars,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  insert into private.star_withdrawals (
    user_id, stars, method, qr_path, esewa_note, gross_amount, tx_fee, tax_amount, platform_fee, net_amount, currency, status
  ) values (
    uid, p_stars, 'eSewa', p_qr_path, clean_note, gross, tx_fee, tax_amt, plat_fee, net_amt, 'NPR', 'pending'
  ) returning id into wd_id;

  bill_obj := jsonb_build_object(
    'withdrawalId', wd_id,
    'method', 'eSewa',
    'status', 'pending',
    'stars', p_stars,
    'gross', gross,
    'txFee', tx_fee,
    'taxAmount', tax_amt,
    'platformFee', plat_fee,
    'netAmount', net_amt,
    'currency', 'NPR',
    'esewaNote', clean_note,
    'requestedAt', now()
  );

  insert into private.star_transactions (user_id, kind, delta, balance_after, note, ref_id, client_tx_id, bill)
    values (uid, 'withdraw', -p_stars, new_bal, 'eSewa withdrawal · NPR ' || net_amt::text || ' net', wd_id, p_tx_id, bill_obj);

  perform private.relay_log(uid, 'star_withdraw_requested', uid, wd_id,
    jsonb_build_object('stars', p_stars, 'gross', gross, 'txFee', tx_fee, 'tax', tax_amt, 'platformFee', plat_fee, 'net', net_amt));

  chat_id := private.relay_chat(uid);
  perform private.relay_say(
    uid,
    'eSewa withdrawal request received for ' || p_stars::text || ' ★ Stars.' ||
      E'\nNet payout to your eSewa QR: NPR ' || net_amt::text ||
      E'\n(Gross NPR ' || gross::text || ' − Transaction fee NPR ' || tx_fee::text ||
      ' − Tax 5% NPR ' || tax_amt::text || ' − Platform fee 10% NPR ' || plat_fee::text || ')' ||
      E'\nWe will send the payout to your eSewa QR and issue your official bill here.',
    jsonb_build_object(
      'k', 'withdraw',
      'stage', 'pending',
      'request', wd_id,
      'stars', p_stars,
      'method', 'eSewa',
      'currency', 'NPR',
      'gross', gross,
      'txFee', tx_fee,
      'taxAmount', tax_amt,
      'platformFee', plat_fee,
      'netAmount', net_amt,
      'qr', p_qr_path,
      'esewaNote', clean_note
    )
  );

  return jsonb_build_object('withdrawalId', wd_id, 'conversationId', chat_id, 'balance', new_bal, 'netAmount', net_amt);
end $$;

-- Expose bonusBalance and withdrawableBalance in wallet_summary (additive, backwards-compatible) ----------------
create or replace function private.wallet_summary()
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  w private.star_wallets;
  tp private.star_topups;
  wd private.star_withdrawals;
  curr text;
begin
  insert into private.star_wallets (user_id) values (uid) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = uid;
  select * into tp from private.star_topups
    where user_id = uid and status in ('awaiting_payment', 'pending', 'needs_more')
    order by created_at desc limit 1;
  select * into wd from private.star_withdrawals
    where user_id = uid and status = 'pending'
    order by created_at desc limit 1;
  select coalesce(s.data ->> 'currency', 'NPR') into curr from private.relay_settings s limit 1;

  return jsonb_build_object(
    'balance', w.balance,
    'bonusBalance', w.bonus_balance,
    'withdrawableBalance', greatest(w.balance - w.bonus_balance, 0),
    'totalEarned', w.total_earned,
    'totalSpent', w.total_spent,
    'currency', coalesce(curr, 'NPR'),
    'verifiedCosts', jsonb_build_object('1', 100, '3', 250, '12', 850),
    'withdrawConfig', jsonb_build_object(
      'minStars', 100,
      'txFee', 10,
      'taxPercent', 5,
      'platformPercent', 10,
      'method', 'eSewa',
      'currency', 'NPR'
    ),
    'openTopup', case when tp.id is null then null else jsonb_build_object(
      'id', tp.id, 'packId', tp.pack_id, 'stars', tp.stars, 'amount', tp.amount,
      'currency', tp.currency, 'status', tp.status, 'reason', tp.reason, 'createdAt', tp.created_at
    ) end,
    'openWithdrawal', case when wd.id is null then null else jsonb_build_object(
      'id', wd.id, 'stars', wd.stars, 'grossAmount', wd.gross_amount,
      'txFee', wd.tx_fee, 'taxAmount', wd.tax_amount, 'platformFee', wd.platform_fee,
      'netAmount', wd.net_amount, 'currency', wd.currency, 'method', wd.method,
      'status', wd.status, 'billNo', wd.bill_no, 'esewaRef', wd.esewa_ref, 'esewaNote', wd.esewa_note,
      'createdAt', wd.created_at
    ) end,
    'packs', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', p.id, 'title', p.title, 'stars', p.stars, 'amount', p.price_amount,
        'currency', p.currency, 'badge', p.badge
      ) order by p.position)
      from private.star_packs p where p.active
    ), '[]'::jsonb),
    'gifts', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', g.id, 'name', g.name, 'emoji', g.emoji, 'stars', g.stars, 'accentHex', g.accent_hex
      ) order by g.position)
      from private.gift_catalog g where g.active
    ), '[]'::jsonb),
    'history', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id', tx.id,
        'kind', tx.kind,
        'delta', tx.delta,
        'balanceAfter', tx.balance_after,
        'giftId', tx.gift_id,
        'giftName', tx.gift_name,
        'giftEmoji', tx.gift_emoji,
        'note', tx.note,
        'bill', tx.bill,
        'createdAt', tx.created_at,
        'counterparty', case when cp.id is null then null else jsonb_build_object(
          'id', cp.id, 'username', coalesce(cp.username, ''), 'name', coalesce(nullif(cp.display_name, ''), cp.username, ''),
          'avatar', cp.avatar_path
        ) end
      ) order by tx.created_at desc)
      from (
        select * from private.star_transactions where user_id = uid order by created_at desc limit 80
      ) tx
      left join public.profiles cp on cp.id = tx.counterparty_id
    ), '[]'::jsonb)
  );
end $$;

-- 6. Fix regular story ownership check (story_of vs close_story_of) in pin_message & can_add_media --------------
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
       and coalesce(c.story_of, c.close_story_of) is distinct from uid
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
       and coalesce(c.story_of, c.close_story_of) is distinct from uid
  ) then
    return false;
  end if;
  perform private.check_can_reach(conversation, uid);
  return private.all_accepted(conversation);
exception when others then
  return false;
end $$;

-- 7. Enforce active Verified expiry in private.set_profile_accent -----------------------------------------------
create or replace function private.set_profile_accent(hex text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  clean text := nullif(btrim(coalesce(hex, '')), '');
  allowed boolean;
begin
  allowed := private.is_verified_active(uid)
    or exists (select 1 from public.profiles p where p.id = uid and p.official);
  if not coalesce(allowed, false) then
    raise exception 'not_allowed';
  end if;
  if clean is not null and clean !~ '^#[0-9A-Fa-f]{6}$' then
    raise exception 'invalid_text';
  end if;
  update public.profiles set accent_color = clean, updated_at = now() where id = uid;
end $function$;

-- 8. Restrict private.can_read_cover to the profile's active cover_path (matching can_read_avatar) --------------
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
  return exists (
      select 1 from public.profiles p
       where p.id = owner_id
         and p.username is not null
         and p.cover_path = object_name
    )
    and not private.is_blocked_between(uid, owner_id);
end $$;

-- 9. Per-user rate limit RPC for Cloudflare TURN credential minting (ice-servers Edge Function) -----------------
create or replace function private.check_turn_rate() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  perform private.check_rate(uid, 'ice_servers', 20, interval '10 minutes');
end $$;

create or replace function public.check_turn_rate() returns void
language sql security invoker set search_path = '' as $$
  select private.check_turn_rate()
$$;

revoke all on function private.check_turn_rate() from public, anon;
revoke all on function public.check_turn_rate() from public, anon;
grant execute on function private.check_turn_rate() to authenticated;
grant execute on function public.check_turn_rate() to authenticated;
