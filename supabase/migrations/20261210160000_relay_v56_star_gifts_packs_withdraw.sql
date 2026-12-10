-- Relay v56: Star Gift Stickers catalog, Star Packs up to 5000 Stars,
-- Pure-Star Verified plans, and Secure eSewa Withdrawal + Custom Relay Payout Bill.

update private.star_packs set active = false where id in ('starter', 'popular', 'plus', 'mega', 'ultra');

insert into private.star_packs (id, title, stars, price_amount, currency, badge, position, active)
values
  ('pack_50',   'Starter',  50,    75,   'NPR', null,             1, true),
  ('pack_100',  'Popular',  100,   140,  'NPR', '1 mo Verified',  2, true),
  ('pack_250',  'Plus',     250,   330,  'NPR', '3 mo Verified',  3, true),
  ('pack_500',  'Pro',      500,   625,  'NPR', 'Popular',        4, true),
  ('pack_1000', 'Elite',    1000,  1200, 'NPR', '1 yr Verified',  5, true),
  ('pack_2500', 'Royal',    2500,  2900, 'NPR', 'Best value',     6, true),
  ('pack_5000', 'Legend',   5000,  5500, 'NPR', 'Mega pack',      7, true)
on conflict (id) do update set
  title = excluded.title,
  stars = excluded.stars,
  price_amount = excluded.price_amount,
  currency = excluded.currency,
  badge = excluded.badge,
  position = excluded.position,
  active = excluded.active;

update private.gift_catalog set active = false where id in ('spark', 'coffee', 'rose', 'heart', 'cake', 'crown', 'diamond', 'rocket');

insert into private.gift_catalog (id, name, emoji, stars, accent_hex, position, active)
values
  ('golden_star',   'Golden Star',   '⭐', 10,   '#F59E0B', 1, true),
  ('lucky_star',    'Lucky Star',    '🌟', 25,   '#10B981', 2, true),
  ('star_heart',    'Star Heart',    '💖', 50,   '#EC4899', 3, true),
  ('shooting_star', 'Shooting Star', '🌠', 100,  '#F97316', 4, true),
  ('star_burst',    'Star Burst',    '✨', 150,  '#F43F5E', 5, true),
  ('star_crown',    'Star Crown',    '👑', 250,  '#EAB308', 6, true),
  ('galaxy_star',   'Galaxy Star',   '🌌', 500,  '#6366F1', 7, true),
  ('supernova',     'Supernova',     '💫', 1000, '#A855F7', 8, true)
on conflict (id) do update set
  name = excluded.name,
  emoji = excluded.emoji,
  stars = excluded.stars,
  accent_hex = excluded.accent_hex,
  position = excluded.position,
  active = excluded.active;

create table if not exists private.star_withdrawals (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  stars bigint not null check (stars >= 100),
  method text not null default 'eSewa' check (method = 'eSewa'),
  qr_path text not null,
  esewa_note text,
  gross_amount numeric not null check (gross_amount > 0),
  tx_fee numeric not null check (tx_fee >= 0),
  tax_amount numeric not null check (tax_amount >= 0),
  platform_fee numeric not null check (platform_fee >= 0),
  net_amount numeric not null check (net_amount > 0),
  currency text not null default 'NPR',
  status text not null default 'pending' check (status in ('pending', 'completed', 'rejected')),
  bill_no text unique,
  esewa_ref text,
  reason text,
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  decided_by uuid references public.profiles(id)
);
create unique index if not exists star_withdrawals_one_pending
  on private.star_withdrawals (user_id)
  where status = 'pending';
create index if not exists star_withdrawals_status_idx
  on private.star_withdrawals (status, created_at desc);
alter table private.star_withdrawals enable row level security;

alter table private.star_transactions add column if not exists bill jsonb;
alter table private.star_transactions drop constraint if exists star_transactions_kind_check;
alter table private.star_transactions add constraint star_transactions_kind_check
  check (kind in ('topup', 'verified', 'gift_sent', 'gift_received', 'admin_grant', 'withdraw', 'withdraw_refund'));

create or replace function private.may_upload_receipt(folder text, request text)
 returns boolean
 language sql stable security definer set search_path = ''
as $$
  select folder = (select auth.uid())::text and (
    request = 'withdraw'
    or exists (
      select 1 from private.relay_verifications v
      where v.id::text = request and v.user_id = (select auth.uid()) and v.status in ('awaiting_payment', 'needs_more')
    )
    or exists (
      select 1 from private.star_topups t
      where t.id::text = request and t.user_id = (select auth.uid()) and t.status in ('awaiting_payment', 'needs_more')
    )
  )
$$;

create or replace function private.verified_star_cost(p_months int) returns bigint
 language sql immutable set search_path = '' as $$
  select case p_months when 12 then 850::bigint when 3 then 250::bigint else 100::bigint end
$$;
revoke all on function private.verified_star_cost(int) from public, anon, authenticated;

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
  new_bal bigint;
  until_ts timestamptz;
  curr text;
  ver_id uuid;
begin
  if months is null or p_tx_id is null then raise exception 'invalid_input'; end if;
  perform private.check_rate(uid, 'star_verified_buy', 10, interval '1 hour');

  insert into private.star_wallets (user_id) values (uid) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = uid for update;

  select * into existing from private.star_transactions
    where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    select p.verified_until into until_ts from public.profiles p where p.id = uid;
    return jsonb_build_object('balance', w.balance, 'cost', abs(existing.delta), 'months', months, 'verifiedUntil', until_ts);
  end if;

  if w.last_debit_at is not null and now() - w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  cost := private.verified_star_cost(months);
  if w.balance < cost then
    raise exception 'insufficient_stars';
  end if;

  select coalesce(s.data ->> 'currency', 'NPR') into curr from private.relay_settings s limit 1;
  new_bal := w.balance - cost;

  update private.star_wallets
     set balance = new_bal,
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
    jsonb_build_object('months', months, 'stars', cost, 'balanceAfter', new_bal));

  perform private.relay_say(
    uid,
    'Congratulations! 🎉 Relay Verified (' || private.relay_plan_label(months) || ') is now active for ' || cost::text || ' ★ Stars' ||
      case when until_ts is not null then ' (active until ' || to_char(until_ts at time zone 'UTC', 'Mon DD, YYYY') || ').' else '.' end,
    jsonb_build_object('k', 'verification', 'stage', 'approved', 'request', ver_id, 'planMonths', months)
  );

  return jsonb_build_object('balance', new_bal, 'cost', cost, 'months', months, 'verifiedUntil', until_ts);
end $$;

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

create or replace function private.request_star_withdrawal(
  p_stars bigint, p_qr_path text, p_esewa_note text, p_tx_id uuid
) returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  w private.star_wallets;
  existing private.star_transactions;
  obj storage.objects;
  clean_note text := nullif(left(btrim(coalesce(p_esewa_note, '')), 120), '');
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
    chat_id := private.relay_chat(uid);
    return jsonb_build_object('withdrawalId', existing.ref_id, 'conversationId', chat_id, 'balance', w.balance);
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

create or replace function private.admin_star_withdrawals(p_status text default 'pending')
 returns jsonb
 language plpgsql stable security definer set search_path = ''
as $$
declare
  _admin uuid := private.require_relay_admin();
  filt text := nullif(btrim(coalesce(p_status, '')), '');
begin
  return coalesce((
    select jsonb_agg(jsonb_build_object(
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
    ) order by wd.created_at desc)
    from private.star_withdrawals wd
    join public.profiles p on p.id = wd.user_id
    where filt is null or filt = 'all' or wd.status = filt
    limit 100
  ), '[]'::jsonb);
end $$;

create or replace function private.admin_decide_star_withdrawal(
  p_id uuid, p_decision text, p_esewa_ref text, p_reason text
) returns void
 language plpgsql security definer set search_path = ''
as $$
declare
  admin_id uuid := private.require_relay_admin();
  wd private.star_withdrawals;
  w private.star_wallets;
  clean_ref text := nullif(left(btrim(coalesce(p_esewa_ref, '')), 64), '');
  clean_reason text := nullif(left(btrim(coalesce(p_reason, '')), 500), '');
  generated_bill text;
  paid_ts timestamptz := now();
  new_bal bigint;
  bill_obj jsonb;
begin
  if p_decision not in ('approve', 'reject') then raise exception 'invalid_decision'; end if;
  if p_decision = 'reject' and clean_reason is null then raise exception 'reason_needed'; end if;

  select * into wd from private.star_withdrawals where id = p_id for update;
  if wd.id is null then raise exception 'not_found'; end if;
  if wd.status <> 'pending' then raise exception 'already_decided'; end if;

  if p_decision = 'approve' then
    generated_bill := 'RLY-' || to_char(paid_ts at time zone 'UTC', 'YYMMDD') || '-' || upper(substr(replace(wd.id::text, '-', ''), 1, 6));
    update private.star_withdrawals
       set status = 'completed',
           bill_no = generated_bill,
           esewa_ref = clean_ref,
           decided_at = paid_ts,
           decided_by = admin_id
     where id = p_id;

    bill_obj := jsonb_build_object(
      'billNo', generated_bill,
      'withdrawalId', wd.id,
      'method', wd.method,
      'status', 'completed',
      'stars', wd.stars,
      'gross', wd.gross_amount,
      'txFee', wd.tx_fee,
      'taxAmount', wd.tax_amount,
      'platformFee', wd.platform_fee,
      'netAmount', wd.net_amount,
      'currency', wd.currency,
      'esewaRef', clean_ref,
      'esewaNote', wd.esewa_note,
      'requestedAt', wd.created_at,
      'paidAt', paid_ts
    );

    update private.star_transactions
       set bill = bill_obj,
           note = 'Paid to eSewa · Bill ' || generated_bill
     where ref_id = wd.id and user_id = wd.user_id and kind = 'withdraw';

    perform private.relay_log(admin_id, 'star_withdraw_approved', wd.user_id, wd.id,
      jsonb_build_object('billNo', generated_bill, 'stars', wd.stars, 'net', wd.net_amount, 'esewaRef', clean_ref));

    perform private.relay_say(
      wd.user_id,
      'Payout sent to your eSewa! ✅' ||
        E'\nBill #' || generated_bill ||
        E'\nNet Paid: ' || wd.currency || ' ' || wd.net_amount::text ||
        case when clean_ref is not null then E'\neSewa Ref: ' || clean_ref else '' end ||
        E'\nThis bill is also saved in your Stars Wallet.',
      jsonb_build_object(
        'k', 'withdraw',
        'stage', 'approved',
        'request', wd.id,
        'billNo', generated_bill,
        'stars', wd.stars,
        'method', wd.method,
        'currency', wd.currency,
        'gross', wd.gross_amount,
        'txFee', wd.tx_fee,
        'taxAmount', wd.tax_amount,
        'platformFee', wd.platform_fee,
        'netAmount', wd.net_amount,
        'esewaRef', clean_ref,
        'esewaNote', wd.esewa_note,
        'paidAt', paid_ts
      )
    );
  else
    update private.star_withdrawals
       set status = 'rejected',
           reason = clean_reason,
           decided_at = paid_ts,
           decided_by = admin_id
     where id = p_id;

    insert into private.star_wallets (user_id) values (wd.user_id) on conflict (user_id) do nothing;
    select * into w from private.star_wallets where user_id = wd.user_id for update;
    new_bal := w.balance + wd.stars;

    update private.star_wallets
       set balance = new_bal,
           total_spent = greatest(total_spent - wd.stars, 0),
           updated_at = now()
     where user_id = wd.user_id;

    update private.star_transactions
       set bill = coalesce(bill, '{}'::jsonb) || jsonb_build_object('status', 'rejected', 'reason', clean_reason),
           note = 'Withdrawal rejected · Refunded'
     where ref_id = wd.id and user_id = wd.user_id and kind = 'withdraw';

    insert into private.star_transactions (user_id, kind, delta, balance_after, note, ref_id)
      values (wd.user_id, 'withdraw_refund', wd.stars, new_bal, 'Withdrawal refunded: ' || clean_reason, wd.id);

    perform private.relay_log(admin_id, 'star_withdraw_rejected', wd.user_id, wd.id,
      jsonb_build_object('stars', wd.stars, 'reason', clean_reason, 'balanceAfter', new_bal));

    perform private.relay_say(
      wd.user_id,
      'Your eSewa withdrawal (' || wd.stars::text || ' ★) wasn''t completed, and ' || wd.stars::text || ' ★ Stars were refunded to your wallet.' ||
        E'\nReason: ' || clean_reason,
      jsonb_build_object('k', 'withdraw', 'stage', 'rejected', 'request', wd.id, 'stars', wd.stars, 'reason', clean_reason)
    );
  end if;
end $$;

create or replace function public.request_star_withdrawal(p_stars bigint, p_qr_path text, p_esewa_note text, p_tx_id uuid) returns jsonb
  language sql security invoker set search_path = '' as $$ select private.request_star_withdrawal(p_stars, p_qr_path, p_esewa_note, p_tx_id) $$;
create or replace function public.admin_star_withdrawals(p_status text default 'pending') returns jsonb
  language sql security invoker set search_path = '' as $$ select private.admin_star_withdrawals(p_status) $$;
create or replace function public.admin_decide_star_withdrawal(p_id uuid, p_decision text, p_esewa_ref text, p_reason text) returns void
  language sql security invoker set search_path = '' as $$ select private.admin_decide_star_withdrawal(p_id, p_decision, p_esewa_ref, p_reason) $$;

revoke all on function private.request_star_withdrawal(bigint, text, text, uuid) from public, anon;
revoke all on function private.admin_star_withdrawals(text) from public, anon;
revoke all on function private.admin_decide_star_withdrawal(uuid, text, text, text) from public, anon;
revoke all on function public.request_star_withdrawal(bigint, text, text, uuid) from public, anon;
revoke all on function public.admin_star_withdrawals(text) from public, anon;
revoke all on function public.admin_decide_star_withdrawal(uuid, text, text, text) from public, anon;

grant execute on function private.request_star_withdrawal(bigint, text, text, uuid) to authenticated;
grant execute on function private.admin_star_withdrawals(text) to authenticated;
grant execute on function private.admin_decide_star_withdrawal(uuid, text, text, text) to authenticated;
grant execute on function public.request_star_withdrawal(bigint, text, text, uuid) to authenticated;
grant execute on function public.admin_star_withdrawals(text) to authenticated;
grant execute on function public.admin_decide_star_withdrawal(uuid, text, text, text) to authenticated;
