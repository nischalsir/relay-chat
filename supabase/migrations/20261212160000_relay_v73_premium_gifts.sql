-- Relay v73: premium gifts.
--
-- 1. The gift catalogue gets a category, a tier, an animation and room for a sound and an art file. The tier is worked
--    out from the price by the database itself, so it can never disagree with what the sender is charged:
--    Basic 1–50, Standard 51–250, Special 251–750, Premium 751–1,500, Legendary 1,501–3,000, Ultra 3,001–5,000.
-- 2. The catalogue goes from 52 to exactly 50 active gifts. High Five and Thumbs Up are switched off, not deleted,
--    so old gift messages and wallet history keep their names. No price changes.
-- 3. A gift can be sent several at a time (1 to 99). send_star_gift_v2 takes the quantity and works out the total
--    itself from the catalogue price. The app never tells the server a price or a balance.
--    The old send_star_gift now calls v2 with a quantity of 1, so older apps keep working unchanged and there is one
--    place that moves Stars for a gift.
-- 4. Each gift transaction records its quantity. Existing rows read as 1.
-- 5. verify_star_gifts lets the people in a chat check that a gift message there matches a real gift transaction,
--    so a hand-made gift message is shown as unconfirmed and never plays. Gift transactions now remember their chat,
--    so group members who were neither sender nor recipient can check them too.
-- 6. wallet_summary returns the new catalogue fields and each transaction's quantity.
-- 7. gift_views records, per person, which gifts' full-screen animation they have already watched, so a gift plays
--    once for each member of a chat and never again, across restarts and devices. One row per gift and person,
--    enforced by the primary key, so two taps or two phones can't make a second record.
--
-- Nothing is reset or recreated and no user data is deleted. Columns are only added.
--
-- Applied to the live database on 2026-12-12 with NIS's yes.

-- 1. Catalogue fields -------------------------------------------------------------------------------------------

alter table private.gift_catalog add column if not exists category text;
alter table private.gift_catalog add column if not exists animation text;
alter table private.gift_catalog add column if not exists sound text;
alter table private.gift_catalog add column if not exists art_key text;
alter table private.gift_catalog add column if not exists tier text generated always as (
  case
    when stars <= 50 then 'basic'
    when stars <= 250 then 'standard'
    when stars <= 750 then 'special'
    when stars <= 1500 then 'premium'
    when stars <= 3000 then 'legendary'
    else 'ultra'
  end
) stored;

alter table private.gift_catalog drop constraint if exists gift_catalog_stars_range;
alter table private.gift_catalog add constraint gift_catalog_stars_range check (stars between 1 and 5000);
alter table private.gift_catalog drop constraint if exists gift_catalog_category_check;
alter table private.gift_catalog add constraint gift_catalog_category_check
  check (category is null or category in ('love', 'nature', 'animals', 'celebration', 'luxury', 'fantasy', 'special'));

-- 2. Exactly 50 active gifts, each with a category and an animation ------------------------------------------------

update private.gift_catalog set active = false where id in ('high_five', 'thumbs_up');

update private.gift_catalog c set category = v.category, animation = v.animation
from (values
  ('little_heart', 'love', 'beat'),
  ('heartbeat', 'love', 'beat'),
  ('chiya', 'special', 'steam'),
  ('momo', 'special', 'steam'),
  ('candy', 'celebration', 'wiggle'),
  ('hello_wave', 'special', 'wiggle'),
  ('lollipop', 'celebration', 'spin'),
  ('ice_cream', 'celebration', 'wiggle'),
  ('cookie', 'celebration', 'spin'),
  ('butterfly', 'nature', 'float'),
  ('sunflower', 'nature', 'bloom'),
  ('donut', 'celebration', 'spin'),
  ('kitty', 'animals', 'wiggle'),
  ('blown_kiss', 'love', 'float'),
  ('teddy', 'love', 'beat'),
  ('puppy', 'animals', 'wiggle'),
  ('rainbow', 'nature', 'glow'),
  ('bouquet', 'love', 'bloom'),
  ('gift_box', 'celebration', 'wiggle'),
  ('blooming_rose', 'love', 'bloom'),
  ('sky_lantern', 'special', 'float'),
  ('headphones', 'luxury', 'beat'),
  ('trophy', 'celebration', 'shine'),
  ('balloons', 'celebration', 'float'),
  ('dancing_star', 'fantasy', 'shine'),
  ('guitar', 'special', 'beat'),
  ('camera', 'luxury', 'flash'),
  ('party_cake', 'celebration', 'flicker'),
  ('party_popper', 'celebration', 'burst'),
  ('rhino', 'animals', 'stomp'),
  ('madal', 'special', 'beat'),
  ('peacock', 'animals', 'bloom'),
  ('treasure', 'luxury', 'shine'),
  ('royal_crown', 'luxury', 'shine'),
  ('unicorn', 'fantasy', 'float'),
  ('diamond_ring', 'love', 'shine'),
  ('love_letter', 'love', 'float'),
  ('fireworks', 'celebration', 'burst'),
  ('sports_car', 'luxury', 'drive'),
  ('motorbike', 'luxury', 'drive'),
  ('yacht', 'luxury', 'drive'),
  ('moon_rocket', 'fantasy', 'launch'),
  ('helicopter', 'luxury', 'float'),
  ('private_jet', 'luxury', 'drive'),
  ('dream_castle', 'fantasy', 'glow'),
  ('flying_dragon', 'fantasy', 'float'),
  ('royal_elephant', 'animals', 'stomp'),
  ('himalaya_sunrise', 'nature', 'sunrise'),
  ('milky_way', 'fantasy', 'glow'),
  ('crown_jewels', 'luxury', 'shine')
) as v(id, category, animation)
where c.id = v.id;

-- 3. Quantity on each gift transaction ----------------------------------------------------------------------------

alter table private.star_transactions add column if not exists quantity integer not null default 1;
alter table private.star_transactions drop constraint if exists star_transactions_quantity_range;
alter table private.star_transactions add constraint star_transactions_quantity_range check (quantity between 1 and 99);
-- The chat a gift was sent in. Null for older gifts and every other kind of transaction.
alter table private.star_transactions add column if not exists conversation_id uuid;
create index if not exists star_transactions_ref_id_idx on private.star_transactions (ref_id) where ref_id is not null;

-- 4. Sending: one function that moves Stars for a gift --------------------------------------------------------

create or replace function private.send_star_gift_v2(
  p_recipient uuid, p_gift_id text, p_quantity integer, p_conversation uuid, p_note text, p_tx_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  g private.gift_catalog;
  sender_w private.star_wallets;
  recip_w private.star_wallets;
  sender_prof public.profiles;
  existing private.star_transactions;
  clean_note text := nullif(left(btrim(coalesce(p_note, '')), 120), '');
  qty integer := coalesce(p_quantity, 1);
  total bigint;
  bonus_used bigint;
  new_sender_bal bigint;
  new_recip_bal bigint;
  group_ref uuid := gen_random_uuid();
begin
  if p_recipient is null or p_gift_id is null or p_conversation is null or p_tx_id is null then
    raise exception 'invalid_input';
  end if;
  if qty < 1 or qty > 99 then
    raise exception 'invalid_quantity';
  end if;
  if p_recipient = uid or p_recipient = private.relay_id() then
    raise exception 'not_allowed';
  end if;
  if private.is_blocked_between(uid, p_recipient) then
    raise exception 'blocked';
  end if;
  -- Both people must be current members of this chat. Works for one-to-one chats and groups alike.
  if not exists (
    select 1 from private.conversation_members m1
    join private.conversation_members m2 on m2.conversation_id = m1.conversation_id
    where m1.conversation_id = p_conversation and m1.user_id = uid and m2.user_id = p_recipient
      and m1.left_seq is null and m2.left_seq is null and not m1.declined and not m2.declined
  ) then
    raise exception 'not_allowed';
  end if;

  -- The price always comes from the catalogue, never from the app.
  select * into g from private.gift_catalog where id = p_gift_id and active;
  if g.id is null then raise exception 'invalid_gift'; end if;
  total := g.stars * qty;

  insert into private.star_wallets (user_id) values (uid), (p_recipient) on conflict (user_id) do nothing;

  perform 1 from private.star_wallets where user_id in (uid, p_recipient) order by user_id asc for update;
  select * into sender_w from private.star_wallets where user_id = uid;
  select * into recip_w from private.star_wallets where user_id = p_recipient;

  -- A retry with the same transaction id returns the first result and charges nothing more.
  select * into existing from private.star_transactions where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    if existing.kind <> 'gift_sent'
        or existing.counterparty_id is distinct from p_recipient
        or existing.gift_id is distinct from g.id
        or existing.quantity is distinct from qty then
      raise exception 'invalid_input';
    end if;
    return jsonb_build_object(
      'txId', coalesce(existing.ref_id, existing.id),
      'giftId', existing.gift_id,
      'giftName', coalesce(existing.gift_name, g.name),
      'giftEmoji', coalesce(existing.gift_emoji, g.emoji),
      'quantity', existing.quantity,
      'unitStars', abs(existing.delta) / greatest(existing.quantity, 1),
      'stars', abs(existing.delta),
      'accentHex', g.accent_hex,
      'tier', g.tier,
      'category', g.category,
      'animation', g.animation,
      'balance', sender_w.balance
    );
  end if;

  perform private.check_rate(uid, 'star_gift', 30, interval '1 hour');

  if sender_w.last_debit_at is not null and now() - sender_w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  if sender_w.balance < total then
    raise exception 'insufficient_stars';
  end if;

  bonus_used := least(sender_w.bonus_balance, total);
  new_sender_bal := sender_w.balance - total;
  new_recip_bal := recip_w.balance + total;
  if new_sender_bal < 0 then
    raise exception 'insufficient_stars';
  end if;

  update private.star_wallets
     set balance = new_sender_bal,
         bonus_balance = greatest(bonus_balance - bonus_used, 0),
         total_spent = total_spent + total,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_recip_bal,
         bonus_balance = bonus_balance + bonus_used,
         total_earned = total_earned + total,
         updated_at = now()
   where user_id = p_recipient;

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id, client_tx_id, quantity,
    conversation_id
  ) values (
    uid, p_recipient, 'gift_sent', -total, new_sender_bal, g.id, g.name, g.emoji, clean_note, group_ref, p_tx_id, qty,
    p_conversation
  );

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id, quantity,
    conversation_id
  ) values (
    p_recipient, uid, 'gift_received', total, new_recip_bal, g.id, g.name, g.emoji, clean_note, group_ref, qty,
    p_conversation
  );

  select p.* into sender_prof from public.profiles p where p.id = uid;
  -- "Asha sent you a gift" / "🌹 Blooming Rose ×3 · 150 Stars added to your wallet · "Happy birthday!""
  perform private.queue_alert_push(
    p_recipient,
    'wallet',
    'star_gift',
    coalesce(nullif(sender_prof.display_name, ''), '@' || coalesce(sender_prof.username, 'A friend')) || ' sent you a gift',
    coalesce(g.emoji, '🎁') || ' ' || g.name
      || case when qty > 1 then ' ×' || qty::text else '' end
      || ' · ' || total::text
      || case when total = 1 then ' Star' else ' Stars' end || ' added to your wallet'
      || case when clean_note is not null then ' · "' || clean_note || '"' else '' end,
    'conversation',
    'star_gift:' || group_ref::text,
    p_conversation,
    sender_prof.avatar_path
  );

  return jsonb_build_object(
    'txId', group_ref,
    'giftId', g.id,
    'giftName', g.name,
    'giftEmoji', g.emoji,
    'quantity', qty,
    'unitStars', g.stars,
    'stars', total,
    'accentHex', g.accent_hex,
    'tier', g.tier,
    'category', g.category,
    'animation', g.animation,
    'balance', new_sender_bal
  );
end $function$;

-- The old entry point, for apps older than 2.6.0: one gift at a time, through the same function.
create or replace function private.send_star_gift(p_recipient uuid, p_gift_id text, p_conversation uuid, p_note text, p_tx_id uuid)
returns jsonb
language sql
security definer
set search_path to ''
as $function$ select private.send_star_gift_v2(p_recipient, p_gift_id, 1, p_conversation, p_note, p_tx_id) $function$;

create or replace function public.send_star_gift_v2(
  p_recipient uuid, p_gift_id text, p_quantity integer, p_conversation uuid, p_note text, p_tx_id uuid
)
returns jsonb
language sql
set search_path to ''
as $function$ select private.send_star_gift_v2(p_recipient, p_gift_id, p_quantity, p_conversation, p_note, p_tx_id) $function$;

revoke all on function private.send_star_gift_v2(uuid, text, integer, uuid, text, uuid) from public, anon;
grant execute on function private.send_star_gift_v2(uuid, text, integer, uuid, text, uuid) to authenticated;
revoke all on function public.send_star_gift_v2(uuid, text, integer, uuid, text, uuid) from public, anon;
grant execute on function public.send_star_gift_v2(uuid, text, integer, uuid, text, uuid) to authenticated;

-- 5. Checking gift messages ----------------------------------------------------------------------------------------

-- Gift messages travel end to end encrypted, so the server can't see them. The app sends the transaction ids it sees
-- in a chat, and gets back the gifts the caller sent or received, plus gifts sent in a chat the caller is in now.
-- Anything else is left out.
create or replace function private.verify_star_gifts(p_tx_ids uuid[])
returns jsonb
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if p_tx_ids is null or cardinality(p_tx_ids) = 0 then
    return '[]'::jsonb;
  end if;
  if cardinality(p_tx_ids) > 100 then
    raise exception 'invalid_input';
  end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'txId', x.ref_id,
      'senderId', x.sender_id,
      'recipientId', x.recipient_id,
      'giftId', x.gift_id,
      'quantity', x.quantity,
      'stars', x.stars,
      'createdAt', x.created_at
    ))
    from (
      select distinct on (t.ref_id)
        t.ref_id,
        case when t.kind = 'gift_sent' then t.user_id else t.counterparty_id end as sender_id,
        case when t.kind = 'gift_sent' then t.counterparty_id else t.user_id end as recipient_id,
        t.gift_id, t.quantity, abs(t.delta) as stars, t.created_at
      from private.star_transactions t
      where t.ref_id = any (p_tx_ids)
        and t.kind in ('gift_sent', 'gift_received')
        and (
          t.user_id = uid
          or (t.kind = 'gift_sent' and t.conversation_id is not null and exists (
            select 1 from private.conversation_members m
            where m.conversation_id = t.conversation_id and m.user_id = uid and m.left_seq is null and not m.declined
          ))
        )
      order by t.ref_id
    ) x
  ), '[]'::jsonb);
end $function$;

create or replace function public.verify_star_gifts(p_tx_ids uuid[])
returns jsonb
language sql
stable
set search_path to ''
as $function$ select private.verify_star_gifts(p_tx_ids) $function$;

revoke all on function private.verify_star_gifts(uuid[]) from public, anon;
grant execute on function private.verify_star_gifts(uuid[]) to authenticated;
revoke all on function public.verify_star_gifts(uuid[]) from public, anon;
grant execute on function public.verify_star_gifts(uuid[]) to authenticated;

-- 7. Who has watched which gift ------------------------------------------------------------------------------

create table if not exists private.gift_views (
  tx_id uuid not null,
  user_id uuid not null references auth.users (id) on delete cascade,
  message_id text,
  viewed_at timestamptz not null default now(),
  primary key (tx_id, user_id)
);
alter table private.gift_views enable row level security;

-- Of [p_tx_ids], the gifts whose full-screen animation I have already watched.
create or replace function private.gift_views_seen(p_tx_ids uuid[])
returns uuid[]
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if p_tx_ids is null or cardinality(p_tx_ids) = 0 then
    return array[]::uuid[];
  end if;
  if cardinality(p_tx_ids) > 200 then
    raise exception 'invalid_input';
  end if;
  return coalesce((
    select array_agg(v.tx_id) from private.gift_views v
    where v.user_id = uid and v.tx_id = any (p_tx_ids)
  ), array[]::uuid[]);
end $function$;

-- Records that I finished or skipped a gift's animation. Recording it twice changes nothing.
create or replace function private.mark_gift_viewed(p_tx_id uuid, p_message_id text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if p_tx_id is null then
    raise exception 'invalid_input';
  end if;
  insert into private.gift_views (tx_id, user_id, message_id)
  values (p_tx_id, uid, nullif(left(coalesce(p_message_id, ''), 100), ''))
  on conflict (tx_id, user_id) do nothing;
end $function$;

create or replace function public.gift_views_seen(p_tx_ids uuid[])
returns uuid[]
language sql
stable
set search_path to ''
as $function$ select private.gift_views_seen(p_tx_ids) $function$;

create or replace function public.mark_gift_viewed(p_tx_id uuid, p_message_id text)
returns void
language sql
set search_path to ''
as $function$ select private.mark_gift_viewed(p_tx_id, p_message_id) $function$;

revoke all on function private.gift_views_seen(uuid[]) from public, anon;
grant execute on function private.gift_views_seen(uuid[]) to authenticated;
revoke all on function public.gift_views_seen(uuid[]) from public, anon;
grant execute on function public.gift_views_seen(uuid[]) to authenticated;
revoke all on function private.mark_gift_viewed(uuid, text) from public, anon;
grant execute on function private.mark_gift_viewed(uuid, text) to authenticated;
revoke all on function public.mark_gift_viewed(uuid, text) from public, anon;
grant execute on function public.mark_gift_viewed(uuid, text) to authenticated;

-- 6. Wallet summary with the new fields -------------------------------------------------------------------------

create or replace function private.wallet_summary()
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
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
        'id', g.id, 'name', g.name, 'emoji', g.emoji, 'stars', g.stars, 'accentHex', g.accent_hex,
        'tier', g.tier, 'category', g.category, 'animation', g.animation, 'sound', g.sound, 'artKey', g.art_key
      ) order by g.stars, g.position)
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
        'quantity', tx.quantity,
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
end $function$;
