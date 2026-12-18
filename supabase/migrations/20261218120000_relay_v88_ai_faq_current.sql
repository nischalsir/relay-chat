-- Relay AI's FAQ matches the app again: gifts come from the gift button (1 ★ to 5,000 ★), calls include group
-- video calls, and deleting an account waits 15 days and can be undone by signing in.
update private.relay_faq set answer =
  'In a chat, tap the gift button in the message box. Pick a gift (1 ★ to 5,000 ★), how many, and in a group who gets it, then tap Send Gift. It plays full screen for everyone in the chat and the Stars move from your wallet to theirs.',
  updated_at = now()
where question = 'How do I send a Star Gift in chat?';

update private.relay_faq set answer =
  'Open the chat with a friend and tap the camera at the top for video, or the phone for voice. In a group chat the same buttons start a group call that rings everyone, up to 8 people. Calls work between friends.',
  updated_at = now()
where question = 'How do I make video calls?';

update private.relay_faq set answer =
  'Settings → Account & security → Danger zone → Delete account, then enter your password. Your account is deactivated at once and erased for good after 15 days. Changed your mind? Sign in within those 15 days and tap "Keep my account" to get everything back.',
  updated_at = now()
where question = 'How do I delete my account?';
