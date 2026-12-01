# Firebase Security

Status: proposed. No rules are written or deployed. They are written and emulator-tested in the phase
that introduces each collection.

## 1. Principles

1. Deny by default. Each allow has a passing test and a matching deny test.
2. Membership is checked against `conversations/{cid}/members/{uid}`, never a client-supplied list.
3. The client cannot write anything another user's trust depends on: usernames, unread counts, call
   state, membership.
4. Notifications come only from functions.

## 2. Firestore rules

| Path | Read | Create | Update | Delete |
|---|---|---|---|---|
| `users/{uid}` | signed in: `get` only, no `list` | server | owner: `displayName`, `bio`, `photoPath`, `updatedAt` | server |
| `users/{uid}/private/*` | owner | owner | owner | no |
| `users/{uid}/devices/*`, `blocks/*` | owner | owner | owner | owner |
| `users/{uid}/inbox/{cid}` | owner | server | owner: `pinned`, `archived`, `mutedUntil` | server |
| `.../inbox/{cid}/hidden/*` | owner | owner | no | owner |
| `usernames`, `rateLimits`, `fanout` | no | server | server | server |
| `conversations/{cid}` | member | server | server | server |
| `.../members/{uid}` | member | server | that member: receipt fields, forward only | server |
| `.../messages/{mid}` | member | see below | see below | no |
| `calls/{id}` | participant | server | server | server |
| `.../signals/*` | participant | participant, `from` = self, call not ended | no | TTL |
| `reports` | no | signed in, self as reporter | no | no |

**Message create:** member; verified email; `senderId` is self; `sentAt == request.time`; client-allowed
type; size and key allow-lists; media paths inside the sender's own folder for that message; not blocked
by the other member (direct chats).

**Message update**, exactly one of:
- edit: sender, `text` + `editedAt` only, not deleted, within 24 hours;
- delete for everyone: sender, fields cleared as specified;
- react: member, `reactions` only, own key only, message not deleted.

Rules allow 10 document lookups per request (20 for batches). Message create needs 2-3.
[Source](https://firebase.google.com/docs/firestore/security/rules-structure)

The block check needs `exists()` on the recipient's block list. Rules can do this without giving the
sender read access, but a rejected write can let a sender infer a block.

## 3. Storage rules

- Read: conversation member, checked with `firestore.exists()` on the member document.
- Create: member, path `uid` is self, size and content type within limits. No overwrites.
- Delete: server only.
- Avatars: signed-in read, owner write.

Cross-service checks allow two Firestore reads per evaluation, need the default database, and need an
IAM permission that the CLI prompts for at first deploy. **The owner must approve that prompt.**
[Source](https://firebase.google.com/docs/rules/manage-deploy)

Declared content types are not proof of file content. Received files open only through Android's
viewers; nothing executes automatically.

## 4. Realtime Database rules

- `/status/{uid}`: write by owner; read by owner or anyone in `/contacts/{uid}`.
- `/typing/{cid}`: read and write own key by members in `/membership/{cid}`.
- `/contacts`, `/membership`: no client access.

## 5. Authentication

- Email and password, with email verification required before messaging.
- A password policy of at least 10 characters, set in the console.
- Email enumeration protection stays on (default for new projects). Reset always shows the same message.
  [Source](https://firebase.google.com/docs/auth/android/password-auth)
- Sign-up still reports an email already in use; App Check limits abuse.
- `signOutEverywhere` revokes refresh tokens. Existing ID tokens stay valid for up to an hour.

## 6. App Check

Register with Play Integrity; run in monitoring first, then enforce per service. Debug builds use the
debug provider with tokens kept out of Git.

| Distribution | `PLAY_RECOGNIZED` | `LICENSED` | Device integrity |
|---|---|---|---|
| Only Google Play | Required | Required | Not checked |
| Only direct install | Not required | Not required | Device integrity |

[Source](https://firebase.google.com/docs/app-check/android/play-integrity-provider)

App Check raises the cost of abuse. It does not replace rules.

## 7. Rate limits (callables, per user, proposed)

| Action | Limit |
|---|---|
| `searchUsers` | 30 / minute |
| `claimUsername` | 5 / day |
| `openDirectConversation` with a new person | 20 / hour |
| `startCall` | 10 / minute |
| `getIceServers` | 20 / hour |

Direct Firestore writes have no built-in rate limit. Message floods are detected in `onMessageCreated`,
which stops notifications and flags the sender. That limits the harm, but is not prevention.

## 8. Secrets

- TURN and other server secrets: Secret Manager, read only by functions.
- `google-services.json` contains identifiers, not secrets. Restrict its API key by package and signing
  certificate.
- Service-account keys: none created, none in the app or Git.
- Signing keys stay outside the repository. `.gitignore` is committed before any code.

## 9. Errors and logs

Functions return fixed codes with no internal detail. Logs and Crashlytics never contain message text,
email addresses, FIDs, SDP or TURN credentials. Crashlytics uses no user identifier.

## 10. Encryption: what is and is not true

- In transit and at rest: yes, by Google.
- **Messages and files are not end-to-end encrypted.** Anyone with admin access to the Firebase project
  can read them. Firebase Authentication does not change that.
- Call media is encrypted between devices with DTLS-SRTP, including through TURN. But the key
  fingerprints travel through our server, so a compromised backend could intercept a call. Do not
  describe calls as verified end-to-end encrypted.

If end-to-end encryption is wanted, it is a separate design on an established protocol (for example the
Signal protocol through a maintained library), and it changes search, previews, multi-device and backup.
Decide before launch: retrofitting is expensive.
