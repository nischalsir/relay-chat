# Download page

The site at https://relay-chat-1fg.pages.dev (Cloudflare Pages project `relay-chat`). Plain HTML, no build step.

- `index.html` + `app.js`: the download button. `app.js` reads the latest GitHub release, so a new release shows up here by itself; nothing to redeploy.
- `privacy.html`: the privacy policy. Keep it true when the app starts using a new service.
- `_headers`: security headers (no inline scripts or styles allowed).
- `u.html` + `u.js` + `card.css`: the public profile card at `/u/<username>`. It reads the `profile-card` Edge Function and only shows a card when the person turned on Public card in Relay; otherwise it is a plain "Open in Relay" invite. `mark.png` is the Relay mark the cards use.

Redeploy after changing a file: `npx wrangler pages deploy web --project-name relay-chat --branch main`.
