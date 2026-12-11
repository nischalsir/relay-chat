-- Relay v65: Upgraded Relay chat auto-replies + categorized push notifications (wallet, social, security).

-- 1. Notification category columns on public.user_settings + backwards-compatible update_settings_v2 ------------
alter table public.user_settings
  add column if not exists notify_social boolean not null default true,
  add column if not exists notify_wallet boolean not null default true,
  add column if not exists notify_security boolean not null default true;

create or replace function private.update_settings_v2(
  messages boolean,
  calls boolean,
  preview boolean,
  last_seen boolean,
  receipts boolean,
  social boolean default true,
  wallet boolean default true,
  security boolean default true
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if num_nulls(messages, calls, preview, last_seen, receipts) > 0 then
    raise exception 'invalid_settings';
  end if;
  update public.user_settings
     set notify_messages = messages,
         notify_calls = calls,
         show_preview = preview,
         share_last_seen = last_seen,
         share_read_receipts = receipts,
         notify_social = coalesce(social, true),
         notify_wallet = coalesce(wallet, true),
         notify_security = coalesce(security, true)
   where user_id = uid;
end $$;

create or replace function public.update_settings_v2(
  notify_messages boolean,
  notify_calls boolean,
  show_preview boolean,
  share_last_seen boolean,
  share_read_receipts boolean,
  notify_social boolean default true,
  notify_wallet boolean default true,
  notify_security boolean default true
) returns void
language sql security invoker set search_path = '' as $$
  select private.update_settings_v2($1, $2, $3, $4, $5, $6, $7, $8)
$$;

revoke all on function private.update_settings_v2(boolean, boolean, boolean, boolean, boolean, boolean, boolean, boolean) from public, anon;
revoke all on function public.update_settings_v2(boolean, boolean, boolean, boolean, boolean, boolean, boolean, boolean) from public, anon;
grant execute on function private.update_settings_v2(boolean, boolean, boolean, boolean, boolean, boolean, boolean, boolean) to authenticated;
grant execute on function public.update_settings_v2(boolean, boolean, boolean, boolean, boolean, boolean, boolean, boolean) to authenticated;

-- 2. Extend push_outbox to support unified 'alert' kind + helper private.queue_alert_push -----------------------
alter table private.push_outbox drop constraint if exists push_outbox_kind_check;
alter table private.push_outbox
  add constraint push_outbox_kind_check
  check (kind in ('message', 'unsent', 'read', 'call', 'call_over', 'friend', 'update', 'alert'));

create or replace function private.queue_alert_push(
  p_recipient uuid,
  p_category text,
  p_event text,
  p_title text,
  p_body text,
  p_target text,
  p_dedupe text,
  p_conversation uuid default null,
  p_avatar text default null
) returns void
language plpgsql security definer set search_path = '' as $$
declare
  allowed boolean := false;
begin
  if p_recipient is null or p_dedupe is null then return; end if;
  if not exists (select 1 from private.devices d where d.user_id = p_recipient and d.notifications_enabled) then
    return;
  end if;

  select case p_category
    when 'wallet' then coalesce(s.notify_wallet, true)
    when 'social' then coalesce(s.notify_social, true)
    when 'security' then coalesce(s.notify_security, true)
    else true
  end into allowed
    from public.user_settings s
   where s.user_id = p_recipient;

  if not coalesce(allowed, true) then return; end if;

  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
  values (
    'alert',
    p_recipient,
    jsonb_strip_nulls(jsonb_build_object(
      'category', p_category,
      'event', p_event,
      'title', left(coalesce(p_title, 'Relay'), 120),
      'body', left(coalesce(p_body, ''), 300),
      'target', coalesce(p_target, 'home'),
      'conversationId', p_conversation::text,
      'senderAvatar', nullif(coalesce(p_avatar, ''), ''),
      'sentAt', (extract(epoch from now()) * 1000)::bigint::text
    )),
    left(p_dedupe, 200)
  )
  on conflict (dedupe_key) do nothing;
end $$;

revoke all on function private.queue_alert_push(uuid, text, text, text, text, text, text, uuid, text) from public, anon, authenticated;

-- 3. Upgraded Relay menu & auto-replies (Invite link, Balance breakdown, Nepali intents, Update, Tickets, Help) -
create or replace function private.relay_menu(uid uuid)
returns void
language sql
security definer
set search_path = ''
as $$
  select private.relay_say(
    uid,
    E'Hi! I''m Relay AI — ask me anything about Relay, Relay Stars, Invite rewards (50 ★), Star Gifts, Verified or eSewa payouts, or pick a shortcut below:',
    jsonb_build_object(
      'k', 'auto',
      'chips', jsonb_build_array('Invite & earn 50 ★', 'My star balance', 'Buy stars', 'Get verified', 'Check update', 'Talk to a person')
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
  bal bigint := 0;
  bonus_bal bigint := 0;
  withdrawable_bal bigint := 0;
  packs_text text;
  open_topup private.star_topups;
  open_wd private.star_withdrawals;
  invited_cnt bigint := 0;
  earned_ref bigint := 0;
  rel private.relay_releases;
  my_ver text;
  tickets_text text;
  wants_verify boolean;
  asks_plans boolean;
  wants_buy_stars boolean;
  wants_balance boolean;
  wants_withdraw boolean;
  wants_gifts boolean;
  wants_invite boolean;
  wants_update boolean;
  wants_tickets boolean;
  wants_lock_help boolean;
  wants_backup_help boolean;
  wants_security_help boolean;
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

  select p.* into prof from public.profiles p where p.id = uid;
  select coalesce(w.balance, 0), coalesce(w.bonus_balance, 0)
    into bal, bonus_bal
    from private.star_wallets w
   where w.user_id = uid;
  bal := coalesce(bal, 0);
  bonus_bal := coalesce(bonus_bal, 0);
  withdrawable_bal := greatest(bal - bonus_bal, 0);

  select st.* into open_topup from private.star_topups st
   where st.user_id = uid and st.status in ('awaiting_payment', 'pending', 'needs_more')
   order by st.created_at desc limit 1;
  select sw.* into open_wd from private.star_withdrawals sw
   where sw.user_id = uid and sw.status = 'pending'
   order by sw.created_at desc limit 1;

  wants_invite := q in (
      'invite & earn 50 ★', 'invite & earn 50', 'invite and earn', 'invite link', 'my invite link',
      'my invites', 'referral', 'refer', 'referral link', 'invite friends', 'earn stars', 'free stars',
      'invite kasari', 'sathi bolaune', 'sathi invite'
    )
    or (q ~ '\m(invite|referral|refer|sathi)\M' and q ~ '\m(link|earn|star|stars|50|bonus|reward|friends|kasari|how)\M');

  wants_verify := q in (
      'get verified', 'verify', 'verification', 'verify me', 'get verification',
      'pay for 1 year', 'renew 1 year', '1 year plan', '12 months',
      'pay for 3 months', 'renew 3 months', '3 months plan', '3 months',
      'pay for 1 month', 'renew verification', 'renew', 'extend verification', '1 month plan',
      'verified kasari', 'verified kasari garne', 'blue tick', 'tick kasari', 'verify kasari'
    )
    or (q ~ '\m(verify|verified|verification|tick|badge)\M'
        and q ~ '\m(get|want|wanna|apply|request|start|need|become|pay|buy|purchase|subscribe|renew|extend|how do i|how can i|kasari)\M'
        and q !~ '\m(mean|means|meaning|what is|whats|why)\M');

  asks_plans := (q ~ '\m(plan|plans|subscription|subscriptions|price|prices|pricing|cost|costs|how much)\M'
        and q ~ '\m(verify|verified|verification|tick|badge)\M')
    or (q ~ '\m(plan|plans|subscription|verify|verified|verification|tick|badge)\M'
        and q !~ '\m(mean|means|meaning|what is|whats|why)\M'
        and private.relay_wanted_months(q) is not null);

  wants_buy_stars := q in (
      'buy stars', 'buy star', 'top up', 'top up stars', 'add stars', 'get stars', 'star packs', 'stars price', 'star prices',
      'star kinne', 'stars kinne', 'star kasari kinne', 'esewa bata star', 'topup garne'
    )
    or (q ~ '\m(star|stars)\M' and q ~ '\m(buy|purchase|topup|top up|add|pack|packs|price|prices|cost|how much|get|kinne)\M'
        and q !~ '\m(withdraw|cashout|cash out|payout|gift|gifts|send|verified|verify|invite|refer)\M');

  wants_balance := q in (
      'my star balance', 'star balance', 'my stars', 'wallet', 'my wallet', 'stars balance', 'check stars', 'how many stars',
      'stars kati cha', 'stars kati', 'kati star', 'mero star', 'mero wallet', 'balance kati'
    );

  wants_withdraw := q in (
      'withdraw stars', 'withdraw', 'esewa withdraw', 'cash out', 'cashout', 'payout', 'withdraw to esewa', 'withdrawal', 'payout status',
      'withdraw kasari', 'esewa bata withdraw', 'esewa ma withdraw', 'paisa nikalne', 'cashout kasari'
    )
    or (q ~ '\m(withdraw|withdrawal|cashout|cash out|payout|nikalne)\M' and q !~ '\m(what is|mean)\M');

  wants_gifts := q in ('send gift', 'send gifts', 'star gifts', 'star gift', 'gifts', 'how to send gift', 'how to send gifts', 'gift kasari');

  wants_update := q in ('check update', 'check updates', 'update', 'updates', 'latest version', 'new version', 'app update', 'update cha');

  wants_tickets := q in ('my tickets', 'ticket status', 'my reports', 'my ticket', 'tickets');

  wants_lock_help := q in ('app lock', 'lock chat', 'locked chats', 'hidden chats', 'secret code', 'hide chat');

  wants_backup_help := q in ('backup', 'chat backup', 'restore chat', 'restore backup', 'backup pin');

  wants_security_help := q in ('passkey', 'change password', 'password change', 'forgot password', 'active devices', 'delete account');

  if q in ('menu', 'options', 'start', '/menu', '/help', 'help') then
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
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite & earn 50 ★', 'Buy stars', 'My star balance'))
    );
  elsif wants_invite then
    select count(*)::bigint into invited_cnt from private.referrals r where r.referrer_id = uid;
    select coalesce(sum(t.delta), 0)::bigint into earned_ref
      from private.star_transactions t
     where t.user_id = uid and t.kind = 'referral_bonus' and t.note like '% joined via your invite';
    msg_text := E'Invite friends & earn 50 ★ each! 🎉\n\n' ||
      case when nullif(prof.username, '') is not null
        then 'Your personal invite link:' || E'\nhttps://relay-chat-1fg.pages.dev/u/' || prof.username || '?ref=' || prof.username || E'\n\n'
        else E'Set a username in Settings → Edit profile to get your personal invite link.\n\n' end ||
      E'Share your link with as many friends as you want! Whenever a new friend opens your link and joins Relay, you both automatically receive 50 ★ bonus Stars (usable for Star Gifts and Relay Verified).\n\n' ||
      '• Friends joined: ' || invited_cnt || E'\n' ||
      '• Bonus Stars earned: ' || greatest(earned_ref, invited_cnt * 50) || ' ★';
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Send gifts'))
    );
  elsif wants_buy_stars then
    select string_agg('• ' || sp.stars || ' ★ — ' || sp.currency || ' ' || sp.price_amount || case when sp.badge is not null then ' (' || sp.badge || ')' else '' end, E'\n' order by sp.position)
      into packs_text
      from private.star_packs sp
     where sp.active = true;

    msg_text := E'Relay Star Packs:\n' || coalesce(packs_text, E'• 50 ★ — NPR 75\n• 100 ★ — NPR 140\n• 250 ★ — NPR 330\n• 500 ★ — NPR 625\n• 1,000 ★ — NPR 1,200\n• 2,500 ★ — NPR 2,900\n• 5,000 ★ — NPR 5,500') ||
      E'\n\nHow to buy:\n1. Open Settings → Wallet → Buy Stars.\n2. Pick a pack to create your order here in Relay chat.\n3. Pay via eSewa and upload your payment screenshot right here.\n\nYour current balance: ' || bal || ' ★.';
    if open_topup.id is not null then
      msg_text := msg_text || E'\n\nYou already have an open top-up for ' || open_topup.stars || ' ★ (' || open_topup.currency || ' ' || open_topup.amount || ') — status: ' || replace(open_topup.status, '_', ' ') || '.';
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('My star balance', 'Get verified', 'Talk to a person'))
    );
  elsif wants_balance then
    msg_text := 'Your Relay Wallet Balance: ' || bal || ' ★' ||
      E'\n• Withdrawable (eSewa): ' || withdrawable_bal || ' ★' ||
      E'\n• Bonus Stars (Gifts & Verified): ' || bonus_bal || ' ★' ||
      E'\n\nOpen Settings → Wallet to view full history, buy Stars, or withdraw to eSewa.';
    if open_topup.id is not null then
      msg_text := msg_text || E'\n• Open top-up: ' || open_topup.stars || ' ★ (' || open_topup.currency || ' ' || open_topup.amount || ') — ' || replace(open_topup.status, '_', ' ') || '.';
    end if;
    if open_wd.id is not null then
      msg_text := msg_text || E'\n• Pending eSewa withdrawal: ' || open_wd.stars || ' ★ (Net payout ' || open_wd.currency || ' ' || open_wd.net_amount || ') — processing.';
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite & earn 50 ★', 'Buy stars', 'Withdraw stars'))
    );
  elsif wants_withdraw then
    msg_text := E'Withdraw Relay Stars to eSewa:\n' ||
      E'1. Open Settings → Wallet → Withdraw.\n' ||
      E'2. Choose your Stars amount (minimum 100 ★ from withdrawable balance).\n' ||
      E'3. Upload your eSewa QR code (eSewa only).\n' ||
      E'4. Review the itemized charges (Transaction fee NPR 10, Tax 5%, Platform fee 10%) and confirm.\n\n' ||
      '• Withdrawable balance: ' || withdrawable_bal || ' ★' ||
      case when bonus_bal > 0 then E'\n• Invite bonus Stars (' || bonus_bal || ' ★) can be used for Star Gifts & Relay Verified, not eSewa payout.' else '' end;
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
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite & earn 50 ★', 'Buy stars', 'My star balance'))
    );
  elsif wants_verify or asks_plans then
    if not private.relay_feature('verification') then
      perform private.relay_say(uid, private.relay_text('not_open'), jsonb_build_object('k', 'auto'));
    else
      msg_text := E'Relay Verified is activated instantly with Relay Stars — no receipt upload needed!\n\n' ||
        E'Plans:\n• 1 month — 100 ★\n• 3 months — 250 ★\n• 1 year — 850 ★\n\n' ||
        E'Open Settings → Relay Verified to activate instantly (bonus Stars from invites work too!).\n' ||
        'Your current balance: ' || bal || ' ★.';
      perform private.relay_say(
        uid,
        msg_text,
        jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite & earn 50 ★', 'Buy stars', 'Verification status'))
      );
    end if;
  elsif wants_update then
    select r.* into rel from private.relay_releases r order by r.published_at desc nulls last, r.announced_at desc limit 1;
    select d.app_version into my_ver from private.devices d where d.user_id = uid and d.app_version <> '' order by d.updated_at desc limit 1;
    if rel.tag is null then
      msg_text := E'Check for the newest Relay APK in Settings → Updates or at:\nhttps://relay-chat-1fg.pages.dev';
    else
      msg_text := 'Newest Relay version: ' || rel.tag ||
        case when my_ver is not null then E'\nYour device: v' || ltrim(my_ver, 'v') else '' end ||
        case when my_ver is not null and ltrim(my_ver, 'v') = ltrim(rel.tag, 'v')
          then E'\n\nYou''re up to date! ✅'
          else E'\n\nOpen Settings → Updates to download the latest APK, or visit:\n' || coalesce(rel.url, 'https://relay-chat-1fg.pages.dev') end;
    end if;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Menu', 'Invite & earn 50 ★', 'Report a problem'))
    );
  elsif wants_tickets then
    select string_agg(
      '• #' || t.number || ' (' || t.kind || ') — ' || t.status || ' · ' || to_char(t.created_at at time zone 'UTC', 'Mon DD') || E'\n  ' || left(t.body, 80),
      E'\n' order by t.created_at desc
    ) into tickets_text
    from (select * from private.relay_tickets where user_id = uid order by created_at desc limit 5) t;
    msg_text := case when tickets_text is null
      then 'You don''t have any support tickets yet. Tap below if you want to report a problem or send feedback!'
      else E'Your recent support tickets:\n' || tickets_text end;
    perform private.relay_say(
      uid,
      msg_text,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Report a problem', 'Send feedback', 'Talk to a person'))
    );
  elsif wants_lock_help then
    perform private.relay_say(
      uid,
      E'App Lock & Hidden Locked Chats:\n' ||
      E'• Lock the whole app: Settings → Privacy → App lock (fingerprint or device PIN).\n' ||
      E'• Lock a single chat: Open the chat → tap their name → turn on Lock chat.\n' ||
      E'• Hide locked chats completely: Settings → Privacy → Hidden locked chats → set a secret code, then type that code in the Chats search bar to open them.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Menu', 'Chat backup', 'Talk to a person'))
    );
  elsif wants_backup_help then
    perform private.relay_say(
      uid,
      E'Encrypted Chat Backup:\n' ||
      E'• Open Settings → Chat backup.\n' ||
      E'• Create a 6-digit backup PIN — your messages are encrypted on your phone before uploading so not even Relay can read them.\n' ||
      E'• When signing in on a new phone, enter your backup PIN in Settings → Chat backup to restore.',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Menu', 'App lock', 'Talk to a person'))
    );
  elsif wants_security_help then
    perform private.relay_say(
      uid,
      E'Account & Security:\n' ||
      E'• Passkeys: Settings → Account & security → Add a passkey.\n' ||
      E'• Change password: Settings → Account & security → Change password (uses a 6-digit email code).\n' ||
      E'• Active devices: Settings → Account & security to view or remove signed-in phones.\n' ||
      E'• Delete account: Settings → Account & security → Danger zone (requires a fresh sign-in within 10 minutes).',
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Menu', 'Check update', 'Talk to a person'))
    );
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

-- 4. Wire Wallet & Rewards pushes: claim_referral, send_star_gift, topup/withdrawal decisions, Verified expiry --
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
  my_avatar text;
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
  perform private.check_rate(uid, 'claim_referral', 10, interval '1 hour');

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

  perform pg_advisory_xact_lock(hashtextextended('referral:' || uid::text, 0));
  if exists (select 1 from private.referrals r where r.referred_id = uid)
      or exists (
        select 1 from private.star_transactions t
         where t.user_id = uid and t.kind = 'referral_bonus' and t.note like 'Joined via %'
      ) then
    raise exception 'already_claimed';
  end if;

  select coalesce(p.username, 'a friend'), p.avatar_path, p.created_at
    into my_username, my_avatar, my_created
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

  if ref_created is null or ref_created >= my_created then
    raise exception 'not_allowed';
  end if;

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
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite & earn 50 ★', 'My star balance', 'Get verified'))
  );

  perform private.queue_alert_push(
    ref_uid,
    'wallet',
    'referral_bonus',
    '🎉 +50 ★ Invite Reward!',
    '@' || my_username || ' joined Relay using your link — you both received 50 ★ bonus Stars!',
    'wallet',
    'referral_bonus:' || bonus_ref::text,
    null,
    my_avatar
  );
end $function$;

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
  perform private.queue_alert_push(
    p_recipient,
    'wallet',
    'star_gift',
    coalesce(g.emoji, '🎁') || ' ' || coalesce(nullif(sender_prof.display_name, ''), '@' || coalesce(sender_prof.username, 'A friend')) || ' sent you a ' || g.name || '!',
    '+' || g.stars::text || ' ★ added to your Relay Wallet' || case when clean_note is not null then ' · "' || clean_note || '"' else '' end,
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
    perform private.queue_alert_push(
      t.user_id, 'wallet', 'topup_approved',
      '✨ ' || t.stars::text || ' ★ Stars added!',
      'Payment verified. Your new Relay Wallet balance is ' || new_bal::text || ' ★.',
      'wallet', 'topup_approved:' || t.id::text
    );
  elsif p_decision = 'reject' then
    perform private.relay_log(admin_id, 'star_topup_rejected', t.user_id, t.id, jsonb_build_object('reason', said, 'stars', t.stars));
    perform private.relay_say(
      t.user_id,
      'Your Star top-up request (' || t.stars::text || ' ★) wasn''t approved.' || E'\nReason: ' || said,
      jsonb_build_object('k', 'topup', 'stage', 'rejected', 'request', t.id, 'stars', t.stars, 'reason', said)
    );
    perform private.queue_alert_push(
      t.user_id, 'wallet', 'topup_rejected',
      'Star top-up update',
      'Your ' || t.stars::text || ' ★ request wasn''t approved: ' || said,
      'wallet', 'topup_rejected:' || t.id::text
    );
  else
    perform private.relay_log(admin_id, 'star_topup_more', t.user_id, t.id, jsonb_build_object('reason', said, 'stars', t.stars));
    perform private.relay_say(
      t.user_id,
      'We need a little more to verify your payment for ' || t.stars::text || ' ★ Stars: ' || said || E'\nPlease upload another clear receipt below.',
      private.star_topup_card(t.id, 'more') || jsonb_build_object('reason', said)
    );
    perform private.queue_alert_push(
      t.user_id, 'wallet', 'topup_more',
      'More info needed for your Star top-up',
      said,
      'wallet', 'topup_more:' || t.id::text || ':' || extract(epoch from now())::bigint::text
    );
  end if;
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
  clean_ref text := nullif(left(btrim(coalesce(p_esewa_ref, '')), 80), '');
  clean_reason text := nullif(left(btrim(coalesce(p_reason, '')), 400), '');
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
        'k', 'withdraw', 'stage', 'approved', 'request', wd.id, 'billNo', generated_bill,
        'stars', wd.stars, 'method', wd.method, 'currency', wd.currency,
        'gross', wd.gross_amount, 'txFee', wd.tx_fee, 'taxAmount', wd.tax_amount,
        'platformFee', wd.platform_fee, 'netAmount', wd.net_amount,
        'esewaRef', clean_ref, 'esewaNote', wd.esewa_note, 'paidAt', paid_ts
      )
    );

    perform private.queue_alert_push(
      wd.user_id, 'wallet', 'withdraw_approved',
      '✅ eSewa payout sent! (' || wd.currency || ' ' || wd.net_amount::text || ')',
      'Bill #' || generated_bill || ' is ready in your Relay Wallet.',
      'wallet', 'withdraw_approved:' || wd.id::text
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

    perform private.queue_alert_push(
      wd.user_id, 'wallet', 'withdraw_rejected',
      'Withdrawal refunded (' || wd.stars::text || ' ★)',
      clean_reason,
      'wallet', 'withdraw_rejected:' || wd.id::text
    );
  end if;
end $$;

-- Verified expiring soon (<= 3 days left) daily reminder job ----------------------------------------------------
create or replace function private.queue_verified_expiry_pushes() returns int
language plpgsql security definer set search_path = '' as $$
declare
  rec record;
  queued int := 0;
begin
  for rec in
    select p.id, p.verified_until,
           greatest(ceil(extract(epoch from (p.verified_until - now())) / 86400.0)::int, 1) as days_left
      from public.profiles p
     where p.verified_at is not null
       and p.verified_until is not null
       and p.verified_until > now()
       and p.verified_until <= now() + interval '3 days'
  loop
    perform private.queue_alert_push(
      rec.id,
      'wallet',
      'verified_expiring',
      '⏳ Relay Verified ends in ' || rec.days_left || ' day' || case when rec.days_left = 1 then '' else 's' end,
      'Renew anytime with Relay Stars in Settings → Relay Verified.',
      'verified',
      'verified_expiring:' || rec.id::text || ':' || to_char(rec.verified_until at time zone 'UTC', 'YYYY-MM-DD')
    );
    queued := queued + 1;
  end loop;
  return queued;
end $$;

revoke all on function private.queue_verified_expiry_pushes() from public, anon, authenticated;

do $$
begin
  if exists (select 1 from pg_namespace where nspname = 'cron') then
    if not exists (select 1 from cron.job where jobname = 'relay_verified_expiry_push') then
      perform cron.schedule('relay_verified_expiry_push', '0 4 * * *', 'select private.queue_verified_expiry_pushes()');
    end if;
  end if;
end $$;

-- 5. Social pushes: Note likes trigger, Story reactions notify_social guard, Group invites & admin promotion ----
create or replace function private.queue_note_like_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  liker public.profiles;
begin
  if new.owner_id = new.liker_id then return null; end if;
  if private.is_blocked_between(new.liker_id, new.owner_id) then return null; end if;
  select p.* into liker from public.profiles p where p.id = new.liker_id;
  perform private.queue_alert_push(
    new.owner_id,
    'social',
    'note_like',
    coalesce(nullif(liker.display_name, ''), '@' || coalesce(liker.username, 'Someone')),
    '❤️ Liked your note',
    'home',
    'note_like:' || new.owner_id::text || ':' || new.liker_id::text || ':' || extract(epoch from new.note_at)::bigint::text,
    null,
    liker.avatar_path
  );
  return null;
end $$;

do $$
begin
  if not exists (
    select 1 from pg_trigger where tgname = 'note_like_push' and tgrelid = 'private.note_likes'::regclass
  ) then
    create trigger note_like_push
      after insert or update of note_at on private.note_likes
      for each row execute function private.queue_note_like_push();
  end if;
end $$;

create or replace function private.queue_story_reaction_push()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  msg private.messages;
  chat private.conversations;
  owner_id uuid;
  reactor public.profiles;
  dm_id uuid;
  nick text;
begin
  select m.* into msg from private.messages m where m.id = new.message_id;
  if msg.id is null or msg.deleted_at is not null then return null; end if;
  select c.* into chat from private.conversations c where c.id = msg.conversation_id;
  owner_id := coalesce(chat.story_of, chat.close_story_of);
  if owner_id is null or owner_id = new.user_id then return null; end if;
  if private.is_blocked_between(new.user_id, owner_id) then return null; end if;
  if not exists (
    select 1 from public.user_settings s where s.user_id = owner_id and coalesce(s.notify_social, true)
  ) then return null; end if;
  if not exists (select 1 from private.devices d where d.user_id = owner_id) then return null; end if;

  select p.* into reactor from public.profiles p where p.id = new.user_id;
  select c.id into dm_id
  from private.conversations c
  join private.conversation_members m1 on m1.conversation_id = c.id and m1.user_id = owner_id
  join private.conversation_members m2 on m2.conversation_id = c.id and m2.user_id = new.user_id
  where c.type = 'direct'
  limit 1;

  if dm_id is not null then
    select m.nickname into nick from private.conversation_members m where m.conversation_id = dm_id and m.user_id = owner_id;
  end if;

  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
  values (
    'message',
    owner_id,
    jsonb_build_object(
      'conversationId', coalesce(dm_id, msg.conversation_id),
      'messageId', 'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji,
      'senderId', new.user_id,
      'senderName', coalesce(nick, nullif(reactor.display_name, ''), reactor.username, 'Someone'),
      'type', 'story_react',
      'request', 'false',
      'senderAvatar', coalesce(reactor.avatar_path, ''),
      'preview', 'Reacted ' || new.emoji || ' to your story',
      'sentAt', (extract(epoch from now()) * 1000)::bigint::text
    ),
    'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji
  )
  on conflict (dedupe_key) do nothing;
  return null;
end $function$;

create or replace function private.create_group(group_id uuid, name text, members uuid[]) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted uuid[];
  member uuid;
  change bigint;
  creator public.profiles;
begin
  name := btrim(coalesce(name, ''));
  if group_id is null or char_length(name) not between 1 and 50 then raise exception 'invalid_name'; end if;
  if exists (select 1 from private.conversations c where c.id = group_id) then
    if private.is_member(group_id, uid) then return group_id; end if;
    raise exception 'invalid_input';
  end if;
  wanted := array(select distinct x from unnest(coalesce(members, '{}')) x where x is not null and x <> uid);
  if cardinality(wanted) not between 1 and private.group_max() - 1 then raise exception 'invalid_members'; end if;
  perform private.check_rate(uid, 'create_group', 10, interval '1 hour');
  if exists (select 1 from private.e2e_devices d where d.user_id = uid and d.level < private.group_level())
      or not exists (select 1 from private.e2e_devices d where d.user_id = uid) then
    raise exception 'needs_update';
  end if;
  foreach member in array wanted loop perform private.check_can_add(uid, member); end loop;
  insert into private.conversations (id, type, title, created_by) values (group_id, 'group', name, uid);
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (group_id, uid, true, true);
  insert into private.conversation_members (conversation_id, user_id, accepted, admin)
    select group_id, x, true, false from unnest(wanted) x;
  change := private.group_notice(group_id, uid, jsonb_build_object('k', 'created', 'name', name));
  perform private.hint(group_id, 'message', change);

  select p.* into creator from public.profiles p where p.id = uid;
  foreach member in array wanted loop
    perform private.queue_alert_push(
      member, 'social', 'group_added',
      '👥 Added to ' || name,
      coalesce(nullif(creator.display_name, ''), '@' || coalesce(creator.username, 'A friend')) || ' created a group and added you.',
      'conversation',
      'group_added:' || group_id::text || ':' || member::text,
      group_id,
      creator.avatar_path
    );
  end loop;
  return group_id;
end $$;

create or replace function private.add_group_members(conversation uuid, members uuid[]) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted uuid[];
  member uuid;
  change bigint;
  group_title text;
  adder public.profiles;
begin
  perform private.require_admin(conversation, uid);
  wanted := array(select distinct x from unnest(coalesce(members, '{}')) x
    where x is not null and not private.is_active_member(conversation, x));
  if cardinality(wanted) = 0 then return; end if;
  perform private.check_rate(uid, 'add_group_members', 50, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null)
      + cardinality(wanted) > private.group_max() then
    raise exception 'group_full';
  end if;
  select coalesce(nullif(c.title, ''), 'a group') into group_title from private.conversations c where c.id = conversation;
  select p.* into adder from public.profiles p where p.id = uid;
  foreach member in array wanted loop
    perform private.check_can_add(uid, member);
    change := private.group_notice(conversation, uid, jsonb_build_object('k', 'added', 'user', member, 'name', private.name_of(member)));
    insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (conversation, member, true, false)
      on conflict (conversation_id, user_id) do update set left_seq = null, admin = false, removed = false, declined = false, accepted = true;
    perform private.queue_alert_push(
      member, 'social', 'group_added',
      '👥 Added to ' || group_title,
      coalesce(nullif(adder.display_name, ''), '@' || coalesce(adder.username, 'A friend')) || ' added you to ' || group_title || '.',
      'conversation',
      'group_added:' || conversation::text || ':' || member::text || ':' || change::text,
      conversation,
      adder.avatar_path
    );
  end loop;
  perform private.hint(conversation, 'message', change);
end $$;

create or replace function private.set_group_admin(conversation uuid, member uuid, make boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
  group_title text;
  actor public.profiles;
begin
  perform private.require_admin(conversation, uid);
  if member = uid then raise exception 'invalid_members'; end if;
  if not private.is_active_member(conversation, member) then raise exception 'not_found'; end if;
  if (select m.admin from private.conversation_members m where m.conversation_id = conversation and m.user_id = member) = coalesce(make, false) then return; end if;
  update private.conversation_members m set admin = coalesce(make, false) where m.conversation_id = conversation and m.user_id = member;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', case when make then 'admin' else 'not_admin' end,
    'user', member, 'name', private.name_of(member)));
  perform private.hint(conversation, 'message', change);
  if coalesce(make, false) then
    select coalesce(nullif(c.title, ''), 'a group') into group_title from private.conversations c where c.id = conversation;
    select p.* into actor from public.profiles p where p.id = uid;
    perform private.queue_alert_push(
      member, 'social', 'group_admin',
      '⭐ Group admin in ' || group_title,
      coalesce(nullif(actor.display_name, ''), '@' || coalesce(actor.username, 'An admin')) || ' made you an admin.',
      'conversation',
      'group_admin:' || conversation::text || ':' || member::text || ':' || change::text,
      conversation,
      actor.avatar_path
    );
  end if;
end $$;

-- 6. Security alert trigger: New device sign-in on an account that already has another device -------------------
create or replace function private.queue_new_device_push() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  -- Only alert when another device is already registered for this account (never spam first sign-up).
  if exists (select 1 from private.devices d where d.user_id = new.user_id and d.fid <> new.fid) then
    perform private.queue_alert_push(
      new.user_id,
      'security',
      'new_device',
      '🔐 New sign-in on ' || coalesce(nullif(btrim(new.model), ''), 'a new device'),
      'If this wasn''t you, open Settings → Account & security to sign out everywhere.',
      'security',
      'new_device:' || new.user_id::text || ':' || left(new.fid, 32)
    );
  end if;
  return null;
end $$;

do $$
begin
  if not exists (
    select 1 from pg_trigger where tgname = 'new_device_push' and tgrelid = 'private.devices'::regclass
  ) then
    create trigger new_device_push
      after insert on private.devices
      for each row execute function private.queue_new_device_push();
  end if;
end $$;
