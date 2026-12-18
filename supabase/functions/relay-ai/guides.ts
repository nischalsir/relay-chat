/** Step-by-step screenshot guides Relay AI can attach to a reply. Pictures live in relay-files/guides/<id>/<n>.png,
 *  captured from a demo account. Add a guide here only once its pictures are uploaded. */
export type GuideStep = { image: string; caption: string }
export type Guide = { title: string; steps: GuideStep[] }

function guide(id: string, title: string, captions: string[]): [string, Guide] {
  return [id, { title, steps: captions.map((caption, i) => ({ image: `guides/${id}/${i + 1}.png`, caption })) }]
}

export const GUIDES: Record<string, Guide> = Object.fromEntries([
  guide('start-channel', 'Start your own channel', [
    'Chats ⋯ → Channels',
    'Tap Start a channel',
    'Name it, say what it is about, then send it for review',
  ]),
  guide('delete-account', 'Delete your account', [
    'Settings → Account & security',
    'Danger zone → Delete account',
    'Enter your password to confirm',
  ]),
  guide('buy-stars', 'Buy Relay Stars', [
    'Settings → Wallet',
    'Tap Buy Stars and pick a pack',
  ]),
  guide('withdraw-stars', 'Withdraw Stars to eSewa', [
    'Settings → Wallet',
    'Tap Withdraw',
  ]),
  guide('get-verified', 'Get Relay Verified', [
    'Settings → Relay Verified',
    'Pick a plan and confirm with your Stars',
  ]),
  guide('chat-backup', 'Back up your chats', [
    'Settings → Chat backup',
    'Set a 6-digit backup PIN, then Back up now',
  ]),
  guide('add-friend', 'Add a friend', [
    'Friends tab → Add friend',
    'Search a username, scan a code or use your contacts',
  ]),
  guide('hidden-chats', 'Hide locked chats with a secret code', [
    'Settings → Privacy',
    'Hidden locked chats → set your secret code',
  ]),
  guide('qr-card', 'Share your Relay card and QR code', [
    'Settings → My QR code',
    'Share card, Save image or Copy link',
  ]),
  guide('change-username', 'Change your username', [
    'Settings → Edit profile',
    'Change Username, then save',
  ]),
  guide('video-message', 'Send a video message', [
    'In a chat, press and hold the camera button',
    'Tap to record, tap again to send',
  ]),
  guide('chat-theme', 'Change a chat\'s theme or wallpaper', [
    'In a chat, tap the name at the top',
    'Theme & wallpaper → pick a bubble colour or wallpaper',
  ]),
])

const MARKER = /\[\s*guide\s*:\s*([a-z0-9-]+)\s*\]/i

/** Removes the model's [guide: id] marker and returns the steps of that guide, or none if it isn't one of ours. */
export function pickGuide(reply: string): { text: string; steps: GuideStep[] } {
  const match = reply.match(MARKER)
  if (!match) return { text: reply, steps: [] }
  const text = reply.replace(MARKER, '').replace(/\s+$/, '').replace(/\n{3,}/g, '\n\n')
  const found = GUIDES[match[1].toLowerCase()]
  return { text, steps: found ? found.steps : [] }
}

/** The part of the system prompt that offers the guides to the model. */
export function guidesPrompt(): string {
  const list = Object.entries(GUIDES).map(([id, g]) => `- ${id}: ${g.title}`).join('\n')
  return [
    'Screenshot guides: when the user asks HOW to do one of these tasks, answer in words as usual and then add, as the very last line, the marker [guide: <id>] with the matching id. The app shows those screenshots under your reply. Use at most one marker, only for these ids, and never for other questions:',
    list,
  ].join('\n')
}
