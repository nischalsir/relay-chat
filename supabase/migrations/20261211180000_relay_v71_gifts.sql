-- Relay v71: gifts in place of Star stickers.
--
-- The chat sticker panel's "Stars" tab becomes "Gifts": 52 gifts from 1 Star up to 5,000 Stars. Up to 499 Stars each
-- price has still gifts and moving ones side by side; from 999 Stars up every gift moves. Sending works exactly as before: the price moves from the
-- sender's wallet to the recipient's, through send_star_gift, with the same checks, limits and history.
--
-- The eight Star stickers are switched off, not deleted, so old gift messages and wallet history keep their names.
-- Apps older than 2.5.0 read the gift list from the server too, so they show and send the new gifts as well.
--
-- Applied to the live database on Dec 11, 2026, on NIS's yes.

update private.gift_catalog set active = false
  where id in ('golden_star', 'lucky_star', 'star_heart', 'shooting_star', 'star_burst', 'star_crown', 'galaxy_star', 'supernova');

insert into private.gift_catalog (id, name, emoji, stars, accent_hex, position, active) values
  ('little_heart', 'Little Heart', '❤️', 1, '#F43F5E', 1, true),
  ('high_five', 'High Five', '🙌', 1, '#F59E0B', 2, true),
  ('thumbs_up', 'Thumbs Up', '👍', 1, '#3B82F6', 3, true),
  ('heartbeat', 'Heartbeat', '💓', 1, '#EC4899', 4, true),
  ('chiya', 'Chiya', '🍵', 5, '#B45309', 5, true),
  ('momo', 'Momo', '🥟', 5, '#D97706', 6, true),
  ('candy', 'Candy', '🍬', 5, '#F472B6', 7, true),
  ('hello_wave', 'Hello Wave', '👋', 5, '#FBBF24', 8, true),
  ('lollipop', 'Lollipop', '🍭', 10, '#EC4899', 9, true),
  ('ice_cream', 'Ice Cream', '🍦', 10, '#F9A8D4', 10, true),
  ('cookie', 'Cookie', '🍪', 10, '#A16207', 11, true),
  ('butterfly', 'Butterfly', '🦋', 10, '#3B82F6', 12, true),
  ('sunflower', 'Sunflower', '🌻', 20, '#EAB308', 13, true),
  ('donut', 'Donut', '🍩', 20, '#DB2777', 14, true),
  ('kitty', 'Kitty', '🐱', 20, '#F59E0B', 15, true),
  ('blown_kiss', 'Blown Kiss', '😘', 20, '#F43F5E', 16, true),
  ('teddy', 'Teddy', '🧸', 30, '#C2410C', 17, true),
  ('puppy', 'Puppy', '🐶', 30, '#A16207', 18, true),
  ('rainbow', 'Rainbow', '🌈', 30, '#8B5CF6', 19, true),
  ('bouquet', 'Bouquet', '💐', 50, '#EC4899', 20, true),
  ('gift_box', 'Gift Box', '🎁', 50, '#EF4444', 21, true),
  ('blooming_rose', 'Blooming Rose', '🌹', 50, '#E11D48', 22, true),
  ('sky_lantern', 'Sky Lantern', '🏮', 50, '#F97316', 23, true),
  ('headphones', 'Headphones', '🎧', 99, '#6366F1', 24, true),
  ('trophy', 'Trophy', '🏆', 99, '#EAB308', 25, true),
  ('balloons', 'Balloons', '🎈', 99, '#EF4444', 26, true),
  ('dancing_star', 'Dancing Star', '🌟', 99, '#F59E0B', 27, true),
  ('guitar', 'Guitar', '🎸', 199, '#DC2626', 28, true),
  ('camera', 'Camera', '📸', 199, '#64748B', 29, true),
  ('party_cake', 'Party Cake', '🎂', 199, '#A855F7', 30, true),
  ('party_popper', 'Party Popper', '🎉', 199, '#F59E0B', 31, true),
  ('rhino', 'Rhino', '🦏', 299, '#78716C', 32, true),
  ('madal', 'Madal', '🥁', 299, '#D97706', 33, true),
  ('peacock', 'Peacock', '🦚', 299, '#0D9488', 34, true),
  ('treasure', 'Treasure', '💰', 499, '#CA8A04', 35, true),
  ('royal_crown', 'Royal Crown', '👑', 499, '#EAB308', 36, true),
  ('unicorn', 'Unicorn', '🦄', 499, '#D946EF', 37, true),
  ('diamond_ring', 'Diamond Ring', '💍', 999, '#0EA5E9', 38, true),
  ('love_letter', 'Love Letter', '💌', 999, '#F43F5E', 39, true),
  ('fireworks', 'Fireworks', '🎆', 999, '#6366F1', 40, true),
  ('sports_car', 'Sports Car', '🏎️', 1499, '#DC2626', 41, true),
  ('motorbike', 'Motorbike', '🏍️', 1499, '#F97316', 42, true),
  ('yacht', 'Yacht', '🛥️', 1499, '#0284C7', 43, true),
  ('moon_rocket', 'Moon Rocket', '🚀', 1999, '#6366F1', 44, true),
  ('helicopter', 'Helicopter', '🚁', 1999, '#16A34A', 45, true),
  ('private_jet', 'Private Jet', '✈️', 1999, '#0EA5E9', 46, true),
  ('dream_castle', 'Dream Castle', '🏰', 2999, '#8B5CF6', 47, true),
  ('flying_dragon', 'Flying Dragon', '🐉', 2999, '#16A34A', 48, true),
  ('royal_elephant', 'Royal Elephant', '🐘', 2999, '#CA8A04', 49, true),
  ('himalaya_sunrise', 'Himalaya Sunrise', '🏔️', 5000, '#F97316', 50, true),
  ('milky_way', 'Milky Way', '🌌', 5000, '#7C3AED', 51, true),
  ('crown_jewels', 'Crown Jewels', '💎', 5000, '#06B6D4', 52, true)
on conflict (id) do update set name = excluded.name, emoji = excluded.emoji, stars = excluded.stars,
  accent_hex = excluded.accent_hex, position = excluded.position, active = true;

-- send_star_gift as it was, with the notification reworded for gifts.
create or replace function private.send_star_gift(p_recipient uuid, p_gift_id text, p_conversation uuid, p_note text, p_tx_id uuid)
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

  select p.* into sender_prof from public.profiles p where p.id = uid;
  -- "Asha sent you a gift" / "🌹 Blooming Rose · 50 Stars added to your wallet · "Happy birthday!""
  perform private.queue_alert_push(
    p_recipient,
    'wallet',
    'star_gift',
    coalesce(nullif(sender_prof.display_name, ''), '@' || coalesce(sender_prof.username, 'A friend')) || ' sent you a gift',
    coalesce(g.emoji, '🎁') || ' ' || g.name || ' · ' || g.stars::text
      || case when g.stars = 1 then ' Star' else ' Stars' end || ' added to your wallet'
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
    'stars', g.stars,
    'accentHex', g.accent_hex,
    'balance', new_sender_bal
  );
end $function$;
