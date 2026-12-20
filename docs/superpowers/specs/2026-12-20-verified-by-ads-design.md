# Verified by ads: Stars, wallet and gifts go away

**Asked for (2026-12-20):** remove Stars, the wallet, eSewa and gifts. Watching a set number of ads gives Relay Verified.
The wallet page becomes a page that counts ads. Update Relay AI, Verified and every description of the app.

**Why:** ads can earn money, and Google bans rewards that are money or can be passed on. Stars were both. Verified only
works inside Relay and can't be given away.

## Rules
- 10 ads = 7 days of Verified, at most 5 counted ads a day. Days add up. Relay admins can change the numbers.
- Only Google's signed server callback counts an ad, once per transaction. The app is never trusted.
- Ads start switched off. Real ads need Relay in an app store first.
- Inviting a friend gives both 3 days of Verified instead of 50 Stars.
- Relay admins can still give or take the badge. The old free month is already gone and stays gone.
- Every channel and group is free to join. Adding someone to a group adds them at once, as before Stars to join.
- Gifts already sent stay in the chat as one line of words ("Sent you Rose 🌹"); they no longer play or cost anything.
- Never ask people to watch ads to "support" anyone, and no ads on private message screens.

## Who builds what
- **agy:** AdMob, the signed callback, ad settings, the ads page, the daily pop-up (v98).
- **Claude:** `private.grant_verified_days` (v97); closing Stars, gifts and Stars to join on the server, and the invite
  reward (v99); Verified pages, Relay AI, FAQ, website, README, privacy page; removing the old app code; tests; release.

## Approaches
1. **Close first, drop later (chosen).** v99 makes the old calls answer "this is gone" and keeps the tables, so people still
   on 2.10.0 get a clear message instead of a crash, and nothing is lost. A later version drops the tables.
2. Drop everything at once: cleaner, but breaks every phone that hasn't updated.
3. Hide it in the app only: old versions could still send Stars.

## Order
v97 can go live any time, it only adds. v98 and v99 go live with the new app version, after the owner has seen it.
