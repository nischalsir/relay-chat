-- Starting FAQ for Relay's automatic answers, written from the app as it is. Admins edit, hide or delete these in
-- Relay admin → FAQ; nothing here is added again once the FAQ has anything in it.
do $$
declare
  start uuid; msgs uuid; calls uuid; groups uuid; account uuid; safety uuid; verify uuid;
begin
  if exists (select 1 from private.relay_faq) then return; end if;
  insert into private.relay_faq_categories (name, position) values ('Getting started', 1) returning id into start;
  insert into private.relay_faq_categories (name, position) values ('Messages', 2) returning id into msgs;
  insert into private.relay_faq_categories (name, position) values ('Calls', 3) returning id into calls;
  insert into private.relay_faq_categories (name, position) values ('Groups', 4) returning id into groups;
  insert into private.relay_faq_categories (name, position) values ('Account', 5) returning id into account;
  insert into private.relay_faq_categories (name, position) values ('Privacy & safety', 6) returning id into safety;
  insert into private.relay_faq_categories (name, position) values ('Verification', 7) returning id into verify;

  insert into private.relay_faq (category_id, position, question, answer, keywords) values
  (verify, 1, 'How do I verify my account?',
   E'Type "verify" here (or tap Get verified). I''ll show the fee and the eSewa QR code. Pay, then send the receipt with the Upload receipt button. The Relay team checks every receipt by hand and messages you here.',
   array['verify', 'verification', 'verified', 'blue tick', 'badge', 'fee', 'cost', 'price', 'how much']),
  (verify, 2, 'What does the verified badge mean?',
   'The verified badge means the Relay team checked this account and approved its verification request. Only the Relay team can give or remove it; nobody can add it to their own profile.',
   array['badge', 'tick', 'verified mean']),
  (verify, 3, 'How long does verification take?',
   'Usually within the waiting time shown when you send your receipt. If it takes longer, I''ll tell you here. Type "status" any time to check.',
   array['how long', 'waiting', 'status']),
  (msgs, 1, 'How do I send photos?',
   'In a chat, tap the paperclip next to the message box, then Gallery to pick photos or videos, or Camera to take one.',
   array['photo', 'photos', 'picture', 'pictures', 'image', 'images', 'pic']),
  (msgs, 2, 'How do I send voice messages?',
   'In a chat, with the message box empty, tap the microphone, talk, then tap send. You can pause or delete the recording before sending.',
   array['voice', 'voice message', 'voice note', 'audio', 'record', 'mic']),
  (msgs, 3, 'How do I send a document or my location?',
   'In a chat, tap the paperclip, then Document or Location.',
   array['document', 'file', 'pdf', 'location']),
  (msgs, 4, 'Are my messages private?',
   E'Chats with friends, groups and stories are end-to-end encrypted: only the people in them can read them.\nThis Relay chat is the exception: messages you send to Relay can be read by the Relay team, so they can help you.',
   array['private', 'encrypted', 'encryption', 'secure', 'safe', 'end to end']),
  (calls, 1, 'How do I make video calls?',
   'Open the chat with a friend and tap the video camera at the top. For a voice call, tap the phone. Calls work between friends.',
   array['video call', 'call', 'calls', 'calling', 'phone', 'voice call']),
  (groups, 1, 'How do I create a group?',
   'In Chats, tap More options (the three dots at the top), then New group. Tick the friends to add, give the group a name, and create it.',
   array['group', 'groups', 'group chat', 'create group', 'new group']),
  (account, 1, 'How do I change my username?',
   'Your username is chosen when you sign up and can''t be changed yet. You can change your name, photo and bio in Profile, then Edit profile.',
   array['username', 'user name', 'change name', 'rename']),
  (account, 2, 'How do I update the app?',
   'When a new version is out, a card at the top of Chats says so: tap Update. I also announce every new version here. You can always download the latest Relay from https://relay-chat-1fg.pages.dev',
   array['update', 'new version', 'upgrade', 'latest', 'download']),
  (account, 3, 'How do I recover my account?',
   'On the sign-in screen, tap Forgot password? and enter your email. Type the code we email you and choose a new password. To get your chats back on a new phone, use Chat backup in Profile before you switch.',
   array['recover', 'forgot', 'password', 'reset', 'lost', 'cant sign in', 'login']),
  (account, 4, 'How do I delete my account?',
   'Profile, then Account & security, then Delete account. This can''t be undone.',
   array['delete account', 'remove account', 'close account']),
  (safety, 1, 'How do I report an account?',
   E'Open your chat with them, tap their name at the top, then Report. You can also type "report" here to tell the Relay team.',
   array['report', 'abuse', 'harassment', 'spam', 'fake', 'scam']),
  (safety, 2, 'How do I block someone?',
   'Open your chat with them, tap their name at the top, then Block. You''ll find everyone you blocked in Profile, then Blocked users.',
   array['block', 'unblock', 'blocked']),
  (safety, 3, 'How do I manage privacy settings?',
   'Profile, then Privacy: turn sharing your last seen and online status on or off, turn read receipts on or off, and lock Relay with your fingerprint.',
   array['privacy', 'last seen', 'read receipts', 'online', 'lock', 'fingerprint']),
  (safety, 4, 'What are the community guidelines?',
   'Be respectful. No harassment, threats, scams, spam or impersonation, and nothing illegal. Accounts that break these rules can lose their verified badge or be removed. Type "report" to tell us about a problem.',
   array['rules', 'guidelines', 'community', 'policy', 'allowed']),
  (start, 1, 'How do I add friends?',
   'Go to Friends and tap Add friend, then search for their username. Or open My QR code in Profile and let them scan it. You can chat once they accept.',
   array['add friend', 'friends', 'find', 'contact', 'qr']);
end $$;
