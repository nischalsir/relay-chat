import { assert, assertEquals, assertRejects } from 'jsr:@std/assert@1'
import { adsLine, askWithBackup, historyMessages, type RecentTurn } from './chat.ts'

const at = (min: number) => new Date(Date.UTC(2026, 11, 20, 10, 0) + min * 60_000).toISOString()
const user = (text: string, min = 0): RecentTurn => ({ role: 'user', text, sent_at: at(min) })
const relay = (text: string, min = 0): RecentTurn => ({ role: 'model', text, sent_at: at(min) })

Deno.test('earlier messages go along in order, without the one being answered', () => {
  const h = historyMessages([user('how do I back up?', 0), relay('Settings → Chat backup.', 1), user('and then?', 2)], 'and then?')
  assertEquals(h, [
    { role: 'user', content: 'how do I back up?' },
    { role: 'assistant', content: 'Settings → Chat backup.' },
  ])
})

Deno.test('"new chat" really starts over', () => {
  const h = historyMessages([user('about groups', 0), relay('Groups hold 32.', 1), user('New chat', 2), relay('Started a fresh AI conversation!', 2), user('hi', 3)], 'hi')
  assert(!h.some((m) => m.content.includes('Groups')))
})

Deno.test("Relay AI's own failures are not remembered", () => {
  const h = historyMessages([
    user('how do I add a song?', 0), relay('Sorry, Relay AI had trouble replying just now. Please try again in a moment, or tap below to reach the Relay team.', 1),
    user('hello?', 2), relay('Hi!', 3), user('the song', 4),
  ], 'the song')
  assertEquals(h, [{ role: 'user', content: 'how do I add a song?\nhello?' }, { role: 'assistant', content: 'Hi!' }])
})

Deno.test('a long break is marked, so old talk is not mistaken for the same question', () => {
  const h = historyMessages([user('I lost my PIN', 0), relay('You can make a new one.', 1), user('hi again', 3 * 24 * 60), user('where is it', 3 * 24 * 60 + 1)], 'where is it')
  assertEquals(h.at(-1), { role: 'user', content: '(3 days later) hi again' })
})

Deno.test('keeps the latest 30 messages', () => {
  const many = Array.from({ length: 80 }, (_, i) => (i % 2 ? relay(`a${i}`, i) : user(`q${i}`, i)))
  const h = historyMessages(many, 'next')
  assertEquals(h.length, 30)
  assertEquals(h.at(-1)?.content, 'a79')
})

Deno.test('the backup model answers when the chosen one is down', async () => {
  const asked: string[] = []
  const r = await askWithBackup(['big', 'small'], (m) => {
    asked.push(m)
    return m === 'big' ? Promise.reject(new Error('model_http_400: DEGRADED function cannot be invoked')) : Promise.resolve('Hi')
  })
  assertEquals([r.text, r.model, asked.join()], ['Hi', 'small', 'big,small'])
})

Deno.test('an empty answer goes to the backup, and the chosen model is asked only once', async () => {
  const r = await askWithBackup(['big', 'small', 'big'], (m) => Promise.resolve(m === 'big' ? '' : 'Hi'))
  assertEquals(r.model, 'small')
})

Deno.test('a wrong key is not tried again', async () => {
  let n = 0
  await assertRejects(() => askWithBackup(['big', 'small'], () => { n++; return Promise.reject(new Error('model_http_401: no')) }))
  assertEquals(n, 1)
})

Deno.test('when every model fails, it says so', async () => {
  await assertRejects(() => askWithBackup(['big', 'small'], () => Promise.reject(new Error('model_http_500: x'))), Error, 'model_http_500')
})

Deno.test('nobody is told to watch ads while ads are off', () => {
  assert(adsLine(false)!.includes('NOT available yet'))
  assert(adsLine(true)!.includes('available now'))
  // An older database doesn't say: then nothing is claimed.
  assertEquals(adsLine(undefined), null)
})
