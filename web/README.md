# Download page

The site at https://relay-chat-1fg.pages.dev (Cloudflare Pages project `relay-chat`). Plain HTML, no build step.

- `index.html` + `app.js`: the download button. `app.js` reads the latest GitHub release, so a new release shows up here by itself; nothing to redeploy.
- `privacy.html`: the privacy policy. Keep it true when the app starts using a new service.
- `_headers`: security headers (no inline scripts or styles allowed).

Redeploy after changing a file: `npx wrangler pages deploy web --project-name relay-chat --branch main`.
