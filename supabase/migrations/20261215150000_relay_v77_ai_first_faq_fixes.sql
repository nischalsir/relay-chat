-- Relay v77: Relay AI answers what people type; the canned replies are for the shortcut buttons only.
--
-- Before, keyword rules ran ahead of the AI: any message with "withdraw" got the withdraw steps, "star" + "get" got the
-- price list ("I paid but didn't get my stars"), and single words like "update", "backup", "renew" or "report" got a
-- canned reply. Now a message goes to the AI unless it is exactly one of the shortcuts (or the Relay team is waiting
-- for an answer). The old function stays, renamed, for those shortcuts and for when the AI can't be reached.

alter function private.relay_answer(uuid, text) rename to relay_answer_shortcuts;

-- The shortcut buttons and commands, as private.relay_words() leaves them ("Invite & earn 50 ★" → "invite earn 50").
create or replace function private.relay_shortcut(q text) returns boolean
language sql immutable set search_path = '' as $$
  select q = any (array[
    'menu', 'help', 'new chat', 'reset chat', 'reset ai', 'clear ai', 'reset', 'cancel',
    'invite earn 50', 'invite and earn', 'invite friends', 'my invite link', 'invite link', 'referral link',
    'my star balance', 'star balance', 'my stars', 'my wallet', 'check stars',
    'buy stars', 'buy star', 'top up stars', 'star packs', 'star prices',
    'withdraw stars', 'withdraw to esewa', 'esewa withdraw', 'payout status',
    'send gifts', 'send gift', 'star gifts', 'how to send gifts',
    'get verified', 'verify me', 'verification status', 'my status', 'renew verification', 'extend verification',
    '1 month plan', '3 months plan', '1 year plan', 'pay for 1 month', 'pay for 3 months', 'pay for 1 year',
    'renew 3 months', 'renew 1 year', 'try free for 1 month', 'start 1 month free trial', 'free trial', 'claim trial',
    'check update', 'check updates', 'latest version', 'new version', 'app update',
    'my tickets', 'ticket status', 'my ticket', 'my reports',
    'app lock', 'lock chat', 'locked chats', 'hidden chats', 'chat backup', 'restore backup', 'backup pin',
    'change password', 'forgot password', 'active devices', 'delete account',
    'talk to a person', 'talk to someone', 'human', 'agent',
    'report a problem', 'report a bug', 'send feedback'
  ])
$$;

create or replace function private.relay_answer(uid uuid, words text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  q text := private.relay_words(words);
  thread private.relay_threads;
begin
  select t.* into thread from private.relay_threads t where t.user_id = uid;
  -- A shortcut button, or an answer the Relay team asked for: handled as before.
  if thread.user_id is null or thread.awaiting is not null or private.relay_shortcut(q) then
    perform private.relay_answer_shortcuts(uid, words);
    return;
  end if;
  if (select count(*) from private.messages m where m.conversation_id = thread.conversation_id and m.sender_id = uid
      and m.sent_at > clock_timestamp() - interval '1 minute') > 12 then
    return;
  end if;
  -- Everything else is a question for Relay AI, which has the whole app guide and this user's live facts.
  if private.relay_poke_ai(uid, words) then
    return;
  end if;
  perform private.relay_answer_shortcuts(uid, words);
end $$;

revoke all on function private.relay_answer(uuid, text), private.relay_shortcut(text) from public, anon, authenticated;

-- The AI is given more of the FAQ, with longer answers.
do $$
declare
  d text := pg_get_functiondef('public.relay_ai_context(uuid, integer)'::regprocedure);
begin
  if position('limit 20' in d) = 0 or position('left(f.answer, 400)' in d) = 0 then
    raise exception 'relay_ai_context changed; update this migration';
  end if;
  execute replace(replace(d, 'limit 20', 'limit 60'), 'left(f.answer, 400)', 'left(f.answer, 700)');
end $$;

-- FAQ answers that no longer match the app. The AI is told the app guide wins, but these are also the fallback replies.
update private.relay_faq set answer = 'Open Settings → Edit profile → Username. You can change it every 15 days (Relay Verified: every 3 days).',
  keywords = array['username', 'user name', 'change username', 'rename', 'handle'], updated_at = now()
  where question = 'How do I change my username?';
update private.relay_faq set answer = 'The blue Verified badge means the account has Relay Verified, activated instantly with Relay Stars in Settings → Relay Verified. It comes with perks like a glow ring around the photo, 10 pinned chats and 60-second video stories.',
  updated_at = now()
  where question = 'What does the verified badge mean?';
update private.relay_faq set answer = 'Settings → Account & security → Danger zone → Delete account. This can''t be undone.', updated_at = now()
  where question = 'How do I delete my account?';
update private.relay_faq set answer = 'Settings → Privacy: Share last seen & online, Read receipts, App lock (fingerprint, face or PIN), Block screenshots, Hidden locked chats and Blocked users.',
  updated_at = now()
  where question = 'How do I manage privacy settings?';
update private.relay_faq set answer = 'Open your chat with them, tap their name at the top, then Block. Everyone you blocked is in Settings → Privacy → Blocked users, where you can unblock them.',
  updated_at = now()
  where question = 'How do I block someone?';
update private.relay_faq set answer = 'On the sign-in screen tap Forgot password and enter your email. Type the code we email you and choose a new password. To get your chats back on a new phone, turn on Settings → Chat backup before you switch, then restore it there with your backup PIN.',
  updated_at = now()
  where question = 'How do I recover my account?';
update private.relay_faq set answer = 'Open your chat with them, tap their name at the top, then Report. You can also tap "Report a problem" here to tell the Relay team.',
  updated_at = now()
  where question = 'How do I report an account?';
update private.relay_faq set answer = 'Be respectful. No harassment, threats, scams, spam or impersonation, and nothing illegal. Accounts that break these rules can lose their Verified badge or be removed. Tap "Report a problem" to tell us about one.',
  updated_at = now()
  where question = 'What are the community guidelines?';
update private.relay_faq set answer = 'Friends tab → Add friend: search by username, Scan a code, or From your contacts. Your own QR code is in Settings → My code. You can chat once they accept.',
  updated_at = now()
  where question = 'How do I add friends?';
update private.relay_faq set answer = 'In a chat, tap the paperclip next to the message box, then Gallery to pick photos or videos, or Camera to take one. Photos and videos you pick together arrive as one album.',
  updated_at = now()
  where question = 'How do I send photos?';
update private.relay_faq set answer = 'In a chat, tap the paperclip, then Document or Location. A location can be sent once, or shared live for 15 minutes, 1 hour or 8 hours; you can stop live sharing any time.',
  keywords = array['document', 'file', 'pdf', 'location', 'live location', 'share location'], updated_at = now()
  where question = 'How do I send a document or my location?';
update private.relay_faq set answer = 'Relay tells you when a new version is out: open Settings → Updates to download and install it. Every new version is also announced here, and you can always get the latest Relay from https://relay-chat-1fg.pages.dev',
  updated_at = now()
  where question = 'How do I update the app?';
update private.relay_faq set answer = 'Share your invite link from Settings → Invite friends. When a new friend opens your link and joins Relay, you both get 50 ★ bonus Stars, which work for Star Gifts and Relay Verified (not eSewa withdrawals).',
  updated_at = now()
  where question = 'How do invite rewards work?';
update private.relay_faq set answer = 'Open Settings → Wallet → Buy Stars, pick a pack (50 ★ up to 5,000 ★), pay via eSewa, and upload your payment screenshot right here in Relay chat. Once the Relay team confirms it, the Stars appear in your wallet.',
  updated_at = now()
  where question = 'How do I buy Relay Stars?';
update private.relay_faq set answer = replace(answer, 'Settings → Relay Stars → Withdraw', 'Settings → Wallet → Withdraw'), updated_at = now()
  where question = 'How do I withdraw Stars to eSewa?';
