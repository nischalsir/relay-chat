-- Relay v99: Stars, the wallet, eSewa, gifts and Stars to join are closed. Relay Verified comes from watching ads (v98),
-- inviting friends, or a Relay admin. Goes live together with the app version that no longer shows them.
-- The tables stay, so nothing is lost and older apps get a clear refusal; a later version can drop them.

-- 1. Nothing can be bought, sent, earned, priced or withdrawn any more --------------------------------------------
do $$
declare
  f record;
begin
  for f in
    select p.oid, p.proname, pg_get_function_arguments(p.oid) args, pg_get_function_result(p.oid) result
      from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'private' and p.proname in (
       'start_star_topup', 'submit_star_topup_receipt', 'request_star_withdrawal', 'send_star_gift', 'send_star_gift_v2',
       'buy_verified_with_stars', 'admin_grant_stars', 'set_join_stars', 'join_with_stars', 'relay_submit_receipt')
  loop
    execute format('create or replace function private.%I(%s) returns %s language plpgsql security definer set search_path = '''' '
      || 'as $f$ begin perform private.require_user(); raise exception ''stars_closed''; end $f$', f.proname, f.args, f.result);
  end loop;
end $$;

update private.star_packs set active = false where active;
update private.gift_catalog set active = false where active;
update private.conversations set join_stars = 0 where join_stars <> 0;
-- Nobody is waiting for a price any more; an admin can simply add them.
delete from private.group_invites where true;

-- 2. Inviting a friend gives both 3 days of Verified --------------------------------------------------------------
create function private.invite_reward_days() returns int language sql immutable set search_path = '' as $$ select 3 $$;
revoke execute on function private.invite_reward_days() from public, anon, authenticated;

do $$
declare
  def text := pg_get_functiondef('private.claim_referral(text)'::regprocedure);
  a int := position('  insert into private.star_wallets (user_id) values (uid), (ref_uid)' in def);
  b int := position('end $function$' in def);
begin
  if a = 0 or b < a then raise exception 'claim_referral is not what v99 expects'; end if;
  def := left(def, a - 1) || $new$  perform private.grant_verified_days(uid, private.invite_reward_days(), 'invite');
  perform private.grant_verified_days(ref_uid, private.invite_reward_days(), 'invite');
  perform private.relay_log(uid, 'referral_reward', ref_uid, bonus_ref,
    jsonb_build_object('days', private.invite_reward_days(), 'referred', uid, 'referrer', ref_uid));
  perform private.relay_say(uid,
    'Invite reward! 🎉 You joined with @' || clean || '''s invite, so you get ' || private.invite_reward_days() || ' days of Relay Verified.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite friends', 'Get verified')));
  perform private.relay_say(ref_uid,
    'Invite reward! 🎉 @' || my_username || ' joined Relay with your invite, so you both get ' || private.invite_reward_days()
      || ' days of Relay Verified.',
    jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite friends', 'Get verified')));
  perform private.queue_alert_push(ref_uid, 'wallet', 'referral_bonus', '🎉 Invite reward',
    '@' || my_username || ' joined with your link. You both get ' || private.invite_reward_days() || ' days of Relay Verified.',
    'verified', 'referral_bonus:' || bonus_ref::text, null, my_avatar);
$new$ || substr(def, b);
  execute def;
end $$;

-- 3. Relay's ready answers ---------------------------------------------------------------------------------------
create function private.verified_how() returns text language sql immutable set search_path = '' as $$
  select E'Relay Verified is free:\n'
    || E'• Watch short ads in Settings → Free Verified. The page shows how many are left and how many days you get.\n'
    || '• Invite a friend: you both get ' || private.invite_reward_days() || E' days.\n\n'
    || 'Days add up. If you don''t see Free Verified in Settings, update Relay first.'
$$;
revoke execute on function private.verified_how() from public, anon, authenticated;

create or replace function private.relay_start_verification(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.relay_say(uid, private.verified_how(), jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Invite friends')));
end $$;

do $$
declare
  f text := 'create or replace function private.relay_start_paid_verification_plan(%s) returns void language plpgsql security definer '
    || 'set search_path = '''' as $f$ begin perform private.relay_start_verification(uid); end $f$';
begin
  execute format(f, pg_get_function_arguments((select p.oid from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'private' and p.proname = 'relay_start_paid_verification_plan')));
end $$;

create or replace function private.relay_menu(uid uuid) returns void language sql security definer set search_path = '' as $$
  select private.relay_say(uid,
    E'Hi! I''m Relay AI. Ask me anything about Relay, or pick a shortcut below:',
    jsonb_build_object('k', 'auto',
      'chips', jsonb_build_array('Get verified', 'Invite friends', 'Check update', 'Report a problem', 'Talk to a person')))
$$;

do $$
declare
  def text := pg_get_functiondef('private.relay_answer_shortcuts(uuid,text)'::regprocedure);
  a int := position('  elsif q in (''try free for 1 month''' in def);
  b int := position('  elsif wants_update then' in def);
begin
  if a = 0 or b < a then raise exception 'relay_answer_shortcuts is not what v99 expects'; end if;
  def := left(def, a - 1) || $new$  elsif wants_invite then
    select count(*)::bigint into invited_cnt from private.referrals r where r.referrer_id = uid;
    perform private.relay_say(uid,
      'Invite friends 🎉 When a new friend joins with your link, you both get ' || private.invite_reward_days() || E' days of Relay Verified.\n\n'
      || case when nullif(prof.username, '') is not null
        then E'Your invite link:\nhttps://relay-chat-1fg.pages.dev/u/' || prof.username || '?ref=' || prof.username || E'\n\n'
        else E'Set a username in Settings → Edit profile to get your invite link.\n\n' end
      || 'Friends joined: ' || invited_cnt,
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Get verified', 'Menu')));
  elsif wants_verify or asks_plans or q in ('try free for 1 month', 'start 1 month free trial', 'free trial', 'claim trial') then
    perform private.relay_start_verification(uid);
  elsif wants_buy_stars or wants_balance or wants_withdraw or wants_gifts then
    perform private.relay_say(uid,
      E'Relay Stars, the wallet, eSewa payments and gifts are no longer part of Relay.\n\n' || private.verified_how(),
      jsonb_build_object('k', 'auto', 'chips', jsonb_build_array('Get verified', 'Invite friends', 'Talk to a person')));
$new$ || substr(def, b);
  def := replace(def, '''Invite & earn 50 ★''', '''Invite friends''');
  execute def;
end $$;

-- 4. What Relay AI is told about the person -------------------------------------------------------------------------
do $$
declare
  def text := pg_get_functiondef((select p.oid from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and p.proname = 'relay_ai_facts'));
  a int := position('    ''currency'', coalesce(' in def);
  b int := position('    ''latestVersion'',' in def);
begin
  if a = 0 or b < a then raise exception 'relay_ai_facts is not what v99 expects'; end if;
  execute left(def, a - 1) || '    ''inviteRewardDays'', private.invite_reward_days(),' || E'\n' || substr(def, b);
end $$;

-- 5. The help answers ----------------------------------------------------------------------------------------------
delete from private.relay_faq where question in
  ('How do I send a Star Gift in chat?', 'How do I buy Relay Stars?', 'How do I withdraw Stars to eSewa?');
update private.relay_faq set answer = 'Open Settings → Free Verified and watch short ads. The page shows how many are left and how many days '
  'you get. You can also invite a friend from Settings → Invite friends: you both get 3 days. Days add up.'
  where question = 'How do I verify my account?';
update private.relay_faq set answer = 'It starts right after the last ad you need, or as soon as a friend joins with your invite link. '
  'It can take a moment for an ad to be counted.' where question = 'How long does verification take?';
update private.relay_faq set answer = 'The blue badge means the account has Relay Verified, which is free: people get it by watching ads or '
  'inviting friends. It does not prove who someone is. It comes with perks like a glow ring around the photo, 10 pinned chats and '
  '60-second video stories.' where question = 'What does the verified badge mean?';
update private.relay_faq set answer = 'Share your invite link from Settings → Invite friends. When a new friend opens your link and joins '
  'Relay, you both get 3 days of Relay Verified.' where question = 'How do invite rewards work?';

-- 6. A button to the ads page, instead of a payment QR code ----------------------------------------------------------
-- Whatever Relay writes (Relay AI, ready answers, help answers), words about the Free Verified page bring a button to it.
-- Older apps don't know 'open' and show the words alone.
create or replace function private.relay_say(uid uuid, words text, payload jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  chat uuid := private.relay_chat(uid);
  change bigint;
  msg uuid := gen_random_uuid();
  at timestamptz;
begin
  if payload is null or payload ->> 'k' is null then raise exception 'invalid_message'; end if;
  if words ilike '%free verified%' then payload := payload || jsonb_build_object('open', 'free_verified'); end if;
  -- Someone who deleted the chat gets it back with the new message.
  update private.conversation_members m set removed = false where m.conversation_id = chat and m.user_id = uid and m.removed;
  change := private.next_change(chat);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text, media)
    values (msg, chat, change, change, private.relay_id(), 'relay', left(words, 4000), payload)
    returning sent_at into at;
  update private.conversations c set last_message_at = at where c.id = chat;
  perform private.hint(chat, 'message', change);
  return msg;
end $$;

-- Payment requests still open are closed, so nobody is asked to pay again.
update private.relay_verifications set status = 'cancelled', decided_at = now()
  where status in ('awaiting_payment', 'needs_more');

-- 7. Questions go to Relay AI, which knows the talk so far; only words that do a job are answered straight away ------
-- (The ready answers about the app lock, backups and so on are still there for when the AI can't be reached.)
create or replace function private.relay_shortcut(q text) returns boolean
language sql immutable set search_path = '' as $$
  select q = any (array[
    'menu', 'help', 'new chat', 'reset chat', 'reset ai', 'clear ai', 'reset', 'cancel',
    'invite earn 50', 'invite and earn', 'invite friends', 'my invite link', 'invite link', 'referral link',
    'get verified', 'verify me', 'verification status', 'my status',
    'check update', 'check updates', 'latest version', 'new version', 'app update',
    'my tickets', 'ticket status', 'my ticket', 'my reports',
    'talk to a person', 'talk to someone', 'human', 'agent',
    'report a problem', 'report a bug', 'send feedback'
  ])
$$;
