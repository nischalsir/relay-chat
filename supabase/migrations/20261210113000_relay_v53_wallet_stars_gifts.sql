-- Relay v53: Secure Stars Wallet, Star Top-ups (via Relay chat payment receipt),
-- Instant Star-based Relay Verification, and Peer-to-Peer Chat Gifts.

create table if not exists private.star_wallets (
  user_id uuid primary key references public.profiles(id) on delete cascade,
  balance bigint not null default 0 check (balance >= 0),
  total_earned bigint not null default 0 check (total_earned >= 0),
  total_spent bigint not null default 0 check (total_spent >= 0),
  last_debit_at timestamptz,
  updated_at timestamptz not null default now()
);
alter table private.star_wallets enable row level security;

create table if not exists private.star_packs (
  id text primary key,
  title text not null,
  stars bigint not null check (stars > 0),
  price_amount numeric not null check (price_amount > 0),
  currency text not null default 'NPR',
  badge text,
  position int not null default 0,
  active boolean not null default true
);
alter table private.star_packs enable row level security;

insert into private.star_packs (id, title, stars, price_amount, currency, badge, position, active)
values
  ('starter', 'Starter', 50, 50, 'NPR', null, 1, true),
  ('popular', 'Popular', 100, 100, 'NPR', '1 mo Verified', 2, true),
  ('plus', 'Plus', 255, 255, 'NPR', '3 mo Verified', 3, true),
  ('mega', 'Mega', 500, 500, 'NPR', 'Best for gifts', 4, true),
  ('ultra', 'Ultra', 840, 840, 'NPR', '1 yr Verified', 5, true)
on conflict (id) do update set
  title = excluded.title,
  stars = excluded.stars,
  price_amount = excluded.price_amount,
  currency = excluded.currency,
  badge = excluded.badge,
  position = excluded.position,
  active = excluded.active;

create table if not exists private.gift_catalog (
  id text primary key,
  name text not null,
  emoji text not null,
  stars bigint not null check (stars > 0),
  accent_hex text not null,
  position int not null default 0,
  active boolean not null default true
);
alter table private.gift_catalog enable row level security;

insert into private.gift_catalog (id, name, emoji, stars, accent_hex, position, active)
values
  ('spark', 'Spark', '✨', 5, '#F59E0B', 1, true),
  ('coffee', 'Coffee', '☕', 10, '#D97706', 2, true),
  ('rose', 'Rose', '🌹', 25, '#E11D48', 3, true),
  ('heart', 'Heart', '💖', 50, '#EC4899', 4, true),
  ('cake', 'Cake', '🎂', 75, '#A855F7', 5, true),
  ('crown', 'Crown', '👑', 100, '#EAB308', 6, true),
  ('diamond', 'Diamond', '💎', 250, '#0EA5E9', 7, true),
  ('rocket', 'Rocket', '🚀', 500, '#6366F1', 8, true)
on conflict (id) do update set
  name = excluded.name,
  emoji = excluded.emoji,
  stars = excluded.stars,
  accent_hex = excluded.accent_hex,
  position = excluded.position,
  active = excluded.active;

create table if not exists private.star_topups (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  pack_id text not null references private.star_packs(id),
  stars bigint not null check (stars > 0),
  amount numeric not null check (amount > 0),
  currency text not null default 'NPR',
  status text not null default 'awaiting_payment'
    check (status in ('awaiting_payment', 'pending', 'needs_more', 'approved', 'rejected', 'cancelled')),
  reason text,
  created_at timestamptz not null default now(),
  submitted_at timestamptz,
  decided_at timestamptz,
  decided_by uuid references public.profiles(id)
);
create unique index if not exists star_topups_one_open
  on private.star_topups (user_id)
  where status in ('awaiting_payment', 'pending', 'needs_more');
create index if not exists star_topups_status_idx
  on private.star_topups (status, created_at desc);
alter table private.star_topups enable row level security;

create table if not exists private.star_topup_receipts (
  id uuid primary key default gen_random_uuid(),
  topup_id uuid not null references private.star_topups(id) on delete cascade,
  user_id uuid not null references public.profiles(id) on delete cascade,
  path text not null,
  file_hash text,
  transaction_id text,
  amount numeric,
  note text,
  created_at timestamptz not null default now()
);
create unique index if not exists star_topup_receipts_hash_ux
  on private.star_topup_receipts (file_hash) where file_hash is not null;
create unique index if not exists star_topup_receipts_tx_ux
  on private.star_topup_receipts (upper(transaction_id)) where transaction_id is not null;
create index if not exists star_topup_receipts_topup_idx
  on private.star_topup_receipts (topup_id, created_at desc);
alter table private.star_topup_receipts enable row level security;

create table if not exists private.star_transactions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references public.profiles(id) on delete cascade,
  counterparty_id uuid references public.profiles(id) on delete set null,
  kind text not null check (kind in ('topup', 'verified', 'gift_sent', 'gift_received', 'admin_grant')),
  delta bigint not null check (delta <> 0),
  balance_after bigint not null check (balance_after >= 0),
  gift_id text references private.gift_catalog(id),
  gift_name text,
  gift_emoji text,
  note text,
  ref_id uuid,
  client_tx_id uuid,
  created_at timestamptz not null default now()
);
create unique index if not exists star_transactions_idempotent_ux
  on private.star_transactions (user_id, client_tx_id) where client_tx_id is not null;
create index if not exists star_transactions_user_recent_idx
  on private.star_transactions (user_id, created_at desc);
alter table private.star_transactions enable row level security;

create or replace function private.may_upload_receipt(folder text, request text)
 returns boolean
 language sql stable security definer set search_path = ''
as $$
  select folder = (select auth.uid())::text and (
    exists (
      select 1 from private.relay_verifications v
      where v.id::text = request and v.user_id = (select auth.uid()) and v.status in ('awaiting_payment', 'needs_more')
    )
    or exists (
      select 1 from private.star_topups t
      where t.id::text = request and t.user_id = (select auth.uid()) and t.status in ('awaiting_payment', 'needs_more')
    )
  )
$$;

create or replace function private.star_topup_card(p_topup uuid, p_stage text)
 returns jsonb
 language sql stable security definer set search_path = ''
as $$
  select jsonb_build_object(
    'k', 'topup',
    'stage', p_stage,
    'request', p_topup,
    'stars', t.stars,
    'fee', t.amount,
    'currency', coalesce(t.currency, s.data ->> 'currency', 'NPR'),
    'method', s.data ->> 'payment_method',
    'note', coalesce(
      nullif(btrim(coalesce(s.data ->> 'payment_note', '')), ''),
      'Scan the QR code, pay the exact amount, and upload your payment screenshot here. Stars are added only after our team verifies your payment.'
    ),
    'qr', s.data ->> 'qr_path',
    'requirements', jsonb_build_array(
      'Pay the exact amount using the QR code above',
      'Upload a clear screenshot showing the transaction ID',
      'Each receipt can only be used once',
      'Stars are credited after our team verifies your payment'
    )
  )
  from private.relay_settings s
  left join private.star_topups t on t.id = p_topup
  limit 1
$$;
revoke all on function private.star_topup_card(uuid, text) from public, anon, authenticated;

create or replace function private.relay_info()
 returns jsonb
 language plpgsql stable security definer set search_path = ''
as $function$
declare
  uid uuid := private.require_user();
  v private.relay_verifications;
  tp private.star_topups;
  prof public.profiles;
  w_bal bigint := 0;
  active boolean;
  s jsonb;
begin
  select x.* into v from private.relay_verifications x where x.user_id = uid order by x.created_at desc limit 1;
  select t.* into tp from private.star_topups t where t.user_id = uid order by t.created_at desc limit 1;
  select p.* into prof from public.profiles p where p.id = uid;
  select coalesce(w.balance, 0) into w_bal from private.star_wallets w where w.user_id = uid;
  select st.data into s from private.relay_settings st limit 1;
  active := prof.id is not null and prof.verified_at is not null
    and (prof.verified_until is null or prof.verified_until > now());
  return jsonb_build_object(
    'relay', private.relay_id(),
    'conversation', (select t.conversation_id from private.relay_threads t where t.user_id = uid),
    'verified', active,
    'verifiedAt', case when active then prof.verified_at else null end,
    'verifiedUntil', case when active then prof.verified_until else null end,
    'planMonths', case when active then (
        select x.plan_months from private.relay_verifications x
        where x.user_id = uid and x.status = 'approved'
        order by coalesce(x.decided_at, x.created_at) desc limit 1
      ) else null end,
    'trialEligible', (prof.id is not null and not prof.verification_trial_used and not active),
    'trialUsed', coalesce(prof.verification_trial_used, false),
    'fee', s -> 'fee',
    'currency', coalesce(s ->> 'currency', 'NPR'),
    'admin', private.is_relay_admin(uid),
    'verificationOpen', private.verification_open(),
    'request', case when v.id is null then null else jsonb_build_object('id', v.id, 'status', v.status, 'reason', v.reason) end,
    'stars', coalesce(w_bal, 0),
    'openTopup', case when tp.id is null then null else jsonb_build_object(
      'id', tp.id, 'packId', tp.pack_id, 'stars', tp.stars, 'amount', tp.amount,
      'currency', tp.currency, 'status', tp.status, 'reason', tp.reason
    ) end,
    'pinned', (select d.message_id from private.relay_deliveries d join private.relay_announcements a on a.id = d.announcement_id
               where d.user_id = uid and a.pinned and a.status = 'sent' order by a.sent_at desc limit 1),
    'prefs', coalesce((select jsonb_build_object('announcements', p.announcements, 'updates', p.updates)
                       from private.relay_prefs p where p.user_id = uid), '{"announcements":true,"updates":true}'));
end $function$;

create or replace function private.wallet_summary()
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  w private.star_wallets;
  tp private.star_topups;
  c1 bigint;
  c3 bigint;
  c12 bigint;
  curr text;
begin
  insert into private.star_wallets (user_id) values (uid) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = uid;
  select * into tp from private.star_topups
    where user_id = uid and status in ('awaiting_payment', 'pending', 'needs_more')
    order by created_at desc limit 1;
  select coalesce(s.data ->> 'currency', 'NPR') into curr from private.relay_settings s limit 1;
  c1 := greatest(coalesce(round(private.relay_plan_fee(1))::bigint, 100), 1);
  c3 := greatest(coalesce(round(private.relay_plan_fee(3))::bigint, 255), 1);
  c12 := greatest(coalesce(round(private.relay_plan_fee(12))::bigint, 840), 1);

  return jsonb_build_object(
    'balance', w.balance,
    'totalEarned', w.total_earned,
    'totalSpent', w.total_spent,
    'currency', coalesce(curr, 'NPR'),
    'verifiedCosts', jsonb_build_object('1', c1, '3', c3, '12', c12),
    'openTopup', case when tp.id is null then null else jsonb_build_object(
      'id', tp.id, 'packId', tp.pack_id, 'stars', tp.stars, 'amount', tp.amount,
      'currency', tp.currency, 'status', tp.status, 'reason', tp.reason, 'createdAt', tp.created_at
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

create or replace function private.start_star_topup(p_pack_id text)
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  pk private.star_packs;
  open_one private.star_topups;
  topup_id uuid;
  method text;
  chat_id uuid;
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

  if open_one.id is null then
    insert into private.star_topups (user_id, pack_id, stars, amount, currency, status)
      values (uid, pk.id, pk.stars, pk.price_amount, pk.currency, 'awaiting_payment')
      returning id into topup_id;
    perform private.relay_log(uid, 'star_topup_started', uid, topup_id,
      jsonb_build_object('packId', pk.id, 'stars', pk.stars, 'amount', pk.price_amount, 'currency', pk.currency));
  else
    topup_id := open_one.id;
    update private.star_topups
       set pack_id = pk.id, stars = pk.stars, amount = pk.price_amount, currency = pk.currency
     where id = topup_id;
  end if;

  perform private.relay_say(
    uid,
    'Buy ' || pk.stars::text || ' ★ Stars (' || pk.title || ' Pack)' ||
      E'\nAmount: ' || pk.currency || ' ' || pk.price_amount::text || ' via ' || method ||
      E'\n\nPay using the QR code below, then tap Upload receipt to send your payment screenshot. Stars are added only after our team verifies your payment.',
    private.star_topup_card(topup_id, case when open_one.status = 'needs_more' then 'more' else 'payment' end)
  );

  return jsonb_build_object('topupId', topup_id, 'conversationId', chat_id, 'status', coalesce(open_one.status, 'awaiting_payment'));
end $$;

create or replace function private.submit_star_topup_receipt(
  p_topup_id uuid, p_file_path text, p_transaction text, p_paid numeric, p_words text
) returns void
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  t private.star_topups;
  obj storage.objects;
  hash text;
  clean_tx text := nullif(upper(regexp_replace(coalesce(p_transaction, ''), '\s', '', 'g')), '');
begin
  perform private.check_rate(uid, 'star_topup_receipt', 6, interval '1 hour');
  select * into t from private.star_topups where id = p_topup_id and user_id = uid for update;
  if t.id is null then raise exception 'not_found'; end if;
  if t.status not in ('awaiting_payment', 'needs_more') then raise exception 'not_open'; end if;
  if p_file_path is null or p_file_path not like uid::text || '/' || p_topup_id::text || '/%' then
    raise exception 'invalid_file';
  end if;
  select o.* into obj from storage.objects o where o.bucket_id = 'relay-receipts' and o.name = p_file_path;
  if obj.id is null or obj.owner_id is distinct from uid::text then raise exception 'invalid_file'; end if;
  if coalesce((obj.metadata ->> 'size')::bigint, 0) not between 1 and 5242880
      or coalesce(obj.metadata ->> 'mimetype', '') not in ('image/jpeg', 'image/png', 'image/webp', 'application/pdf') then
    raise exception 'invalid_file';
  end if;
  if clean_tx is not null and clean_tx !~ '^[A-Z0-9-]{4,64}$' then raise exception 'invalid_transaction'; end if;
  if p_paid is not null and (p_paid <= 0 or p_paid >= 1000000) then raise exception 'invalid_amount'; end if;
  if char_length(coalesce(p_words, '')) > 500 then raise exception 'invalid_text'; end if;

  hash := nullif(obj.metadata ->> 'eTag', '');
  if hash is not null and (
    exists (select 1 from private.star_topup_receipts r where r.file_hash = hash)
    or exists (select 1 from private.relay_receipts r where r.file_hash = hash)
  ) then
    raise exception 'duplicate_receipt';
  end if;
  if clean_tx is not null and (
    exists (select 1 from private.star_topup_receipts r where upper(r.transaction_id) = clean_tx)
    or exists (select 1 from private.relay_receipts r where upper(r.transaction_id) = clean_tx)
  ) then
    raise exception 'duplicate_transaction';
  end if;

  insert into private.star_topup_receipts (topup_id, user_id, path, file_hash, transaction_id, amount, note)
    values (p_topup_id, uid, p_file_path, hash, clean_tx, p_paid, nullif(btrim(coalesce(p_words, '')), ''));
  update private.star_topups
     set status = 'pending', submitted_at = now(), reason = null
   where id = p_topup_id;

  perform private.relay_log(uid, 'star_topup_receipt', uid, p_topup_id,
    jsonb_build_object('path', p_file_path, 'transaction', clean_tx, 'amount', p_paid, 'stars', t.stars));
  perform private.relay_say(
    uid,
    'Payment receipt received for ' || t.stars::text || ' ★ Stars! Our team is verifying your payment and will credit your wallet shortly.',
    jsonb_build_object('k', 'topup', 'stage', 'received', 'request', p_topup_id, 'stars', t.stars, 'receipt', p_file_path)
  );
exception when unique_violation then
  raise exception 'duplicate_receipt';
end $$;

create or replace function private.cancel_star_topup(p_topup_id uuid)
 returns void
 language plpgsql security definer set search_path = ''
as $$
declare
  uid uuid := private.require_user();
  t private.star_topups;
begin
  select * into t from private.star_topups where id = p_topup_id and user_id = uid for update;
  if t.id is null then raise exception 'not_found'; end if;
  if t.status not in ('awaiting_payment', 'needs_more') then raise exception 'not_open'; end if;
  update private.star_topups set status = 'cancelled', decided_at = now() where id = p_topup_id;
  perform private.relay_log(uid, 'star_topup_cancelled', uid, p_topup_id, jsonb_build_object('stars', t.stars));
  perform private.relay_say(
    uid,
    'Star top-up request cancelled. You can buy Stars anytime from your Wallet.',
    jsonb_build_object('k', 'topup', 'stage', 'cancelled', 'request', p_topup_id, 'stars', t.stars)
  );
end $$;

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

  cost := greatest(coalesce(round(private.relay_plan_fee(months))::bigint, case months when 12 then 840 when 3 then 255 else 100 end), 1);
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
      'txId', existing.id,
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

create or replace function private.admin_star_topups(p_status text default 'pending')
 returns jsonb
 language plpgsql stable security definer set search_path = ''
as $$
declare
  _admin uuid := private.require_relay_admin();
  filt text := nullif(btrim(coalesce(p_status, '')), '');
begin
  return coalesce((
    select jsonb_agg(jsonb_build_object(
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
    ) order by coalesce(t.submitted_at, t.created_at) desc)
    from private.star_topups t
    join public.profiles p on p.id = t.user_id
    where filt is null or filt = 'all' or t.status = filt
    limit 100
  ), '[]'::jsonb);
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
  if p_decision = 'approve' and not exists (select 1 from private.star_topup_receipts r where r.topup_id = p_topup_id) then
    raise exception 'no_receipt';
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

create or replace function private.admin_grant_stars(p_username text, p_stars bigint, p_reason text)
 returns jsonb
 language plpgsql security definer set search_path = ''
as $$
declare
  admin_id uuid := private.require_relay_admin();
  clean_user text := lower(ltrim(btrim(coalesce(p_username, '')), '@'));
  clean_reason text := nullif(btrim(coalesce(p_reason, '')), '');
  target_id uuid;
  w private.star_wallets;
  new_bal bigint;
begin
  if p_stars is null or p_stars <= 0 or p_stars > 100000 then raise exception 'invalid_amount'; end if;
  if clean_reason is null or char_length(clean_reason) > 200 then raise exception 'reason_needed'; end if;
  select id into target_id from public.profiles where lower(username) = clean_user limit 1;
  if target_id is null then raise exception 'not_found'; end if;

  insert into private.star_wallets (user_id) values (target_id) on conflict (user_id) do nothing;
  select * into w from private.star_wallets where user_id = target_id for update;
  new_bal := w.balance + p_stars;
  update private.star_wallets
     set balance = new_bal, total_earned = total_earned + p_stars, updated_at = now()
   where user_id = target_id;
  insert into private.star_transactions (user_id, kind, delta, balance_after, note)
    values (target_id, 'admin_grant', p_stars, new_bal, clean_reason);
  perform private.relay_log(admin_id, 'star_admin_grant', target_id, null,
    jsonb_build_object('stars', p_stars, 'reason', clean_reason, 'balanceAfter', new_bal));
  perform private.relay_say(
    target_id,
    '✨ ' || p_stars::text || ' ★ Stars were added to your Relay Wallet (' || clean_reason || '). New balance: ' || new_bal::text || ' ★.',
    jsonb_build_object('k', 'topup', 'stage', 'approved', 'stars', p_stars)
  );
  return jsonb_build_object('balance', new_bal);
end $$;

create or replace function public.wallet_summary() returns jsonb
  language sql security invoker set search_path = '' as $$ select private.wallet_summary() $$;
create or replace function public.start_star_topup(p_pack_id text) returns jsonb
  language sql security invoker set search_path = '' as $$ select private.start_star_topup(p_pack_id) $$;
create or replace function public.submit_star_topup_receipt(p_topup_id uuid, p_file_path text, p_transaction text, p_paid numeric, p_words text) returns void
  language sql security invoker set search_path = '' as $$ select private.submit_star_topup_receipt(p_topup_id, p_file_path, p_transaction, p_paid, p_words) $$;
create or replace function public.cancel_star_topup(p_topup_id uuid) returns void
  language sql security invoker set search_path = '' as $$ select private.cancel_star_topup(p_topup_id) $$;
create or replace function public.buy_verified_with_stars(p_months int, p_tx_id uuid) returns jsonb
  language sql security invoker set search_path = '' as $$ select private.buy_verified_with_stars(p_months, p_tx_id) $$;
create or replace function public.send_star_gift(p_recipient uuid, p_gift_id text, p_conversation uuid, p_note text, p_tx_id uuid) returns jsonb
  language sql security invoker set search_path = '' as $$ select private.send_star_gift(p_recipient, p_gift_id, p_conversation, p_note, p_tx_id) $$;
create or replace function public.admin_star_topups(p_status text default 'pending') returns jsonb
  language sql security invoker set search_path = '' as $$ select private.admin_star_topups(p_status) $$;
create or replace function public.admin_decide_star_topup(p_topup_id uuid, p_decision text, p_reason text) returns void
  language sql security invoker set search_path = '' as $$ select private.admin_decide_star_topup(p_topup_id, p_decision, p_reason) $$;
create or replace function public.admin_grant_stars(p_username text, p_stars bigint, p_reason text) returns jsonb
  language sql security invoker set search_path = '' as $$ select private.admin_grant_stars(p_username, p_stars, p_reason) $$;

revoke all on function private.wallet_summary() from public, anon;
revoke all on function private.start_star_topup(text) from public, anon;
revoke all on function private.submit_star_topup_receipt(uuid, text, text, numeric, text) from public, anon;
revoke all on function private.cancel_star_topup(uuid) from public, anon;
revoke all on function private.buy_verified_with_stars(int, uuid) from public, anon;
revoke all on function private.send_star_gift(uuid, text, uuid, text, uuid) from public, anon;
revoke all on function private.admin_star_topups(text) from public, anon;
revoke all on function private.admin_decide_star_topup(uuid, text, text) from public, anon;
revoke all on function private.admin_grant_stars(text, bigint, text) from public, anon;

revoke all on function public.wallet_summary() from public, anon;
revoke all on function public.start_star_topup(text) from public, anon;
revoke all on function public.submit_star_topup_receipt(uuid, text, text, numeric, text) from public, anon;
revoke all on function public.cancel_star_topup(uuid) from public, anon;
revoke all on function public.buy_verified_with_stars(int, uuid) from public, anon;
revoke all on function public.send_star_gift(uuid, text, uuid, text, uuid) from public, anon;
revoke all on function public.admin_star_topups(text) from public, anon;
revoke all on function public.admin_decide_star_topup(uuid, text, text) from public, anon;
revoke all on function public.admin_grant_stars(text, bigint, text) from public, anon;

grant execute on function private.wallet_summary() to authenticated;
grant execute on function private.start_star_topup(text) to authenticated;
grant execute on function private.submit_star_topup_receipt(uuid, text, text, numeric, text) to authenticated;
grant execute on function private.cancel_star_topup(uuid) to authenticated;
grant execute on function private.buy_verified_with_stars(int, uuid) to authenticated;
grant execute on function private.send_star_gift(uuid, text, uuid, text, uuid) to authenticated;
grant execute on function private.admin_star_topups(text) to authenticated;
grant execute on function private.admin_decide_star_topup(uuid, text, text) to authenticated;
grant execute on function private.admin_grant_stars(text, bigint, text) to authenticated;

grant execute on function public.wallet_summary() to authenticated;
grant execute on function public.start_star_topup(text) to authenticated;
grant execute on function public.submit_star_topup_receipt(uuid, text, text, numeric, text) to authenticated;
grant execute on function public.cancel_star_topup(uuid) to authenticated;
grant execute on function public.buy_verified_with_stars(int, uuid) to authenticated;
grant execute on function public.send_star_gift(uuid, text, uuid, text, uuid) to authenticated;
grant execute on function public.admin_star_topups(text) to authenticated;
grant execute on function public.admin_decide_star_topup(uuid, text, text) to authenticated;
grant execute on function public.admin_grant_stars(text, bigint, text) to authenticated;
