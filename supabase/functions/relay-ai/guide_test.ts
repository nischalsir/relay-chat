import { assert } from 'jsr:@std/assert@1'
import { APP_GUIDE } from './guide.ts'

// Every question people really ask, and the words the guide must hold so Relay AI can answer it.
const MUST_COVER: Record<string, string[]> = {
  'start a channel': ['Apply for a channel', 'ID', 'Relay reviews each channel', 'deleted once', 'asks for more'],
  'follow a channel': ['Chats ⋯ → Channels', 'Unfollow'],
  'delete a channel': ['Delete channel', 'Keep channel', 'shows as deleted'],
  'charge stars to join': ['Stars to join', 'Edit page', 'Group info', '10,000', '24 hours', "aren't given back"],
  'run your channel': ['Edit page', 'Countdown', 'Announcement', 'tap your name'],
  'video message': ['hold the camera button', 'up to a minute'],
  'group video call': ['group voice or video call', 'up to 8 people'],
  'delete account': ['Delete account', '15 days', 'Keep my account'],
  'deleted friend': ['plain grey photo', 'one tick'],
  'phone number': ['Settings → Phone number'],
  'weak network': ['Weak or no internet', 'clock'],
  'tablet': ['Tablets'],
  'highlights': ['Add to highlight'],
  'profile card': ['My QR code', 'Public card'],
  'social links and song': ['Social links', 'Profile song'],
  'sounds': ['Ringtone', 'Sound for this chat'],
  'folders': ['folder'],
  'message requests': ['Requests'],
  'text size': ['Text size'],
  'share into relay': ['Share into Relay'],
  'photo editing': ['draw on it', 'trim'],
  'wallet': ['Settings → Wallet'],
  'verified plans': ['100 ★', '250 ★', '850 ★'],
  'backup': ['Chat backup', 'PIN'],
}

for (const [topic, phrases] of Object.entries(MUST_COVER)) {
  Deno.test(`the guide covers ${topic}`, () => {
    for (const phrase of phrases) assert(APP_GUIDE.includes(phrase), `missing "${phrase}"`)
  })
}

Deno.test('the guide never names the old wallet path', () => {
  assert(!APP_GUIDE.includes('Settings → Relay Stars'))
})
