import { assert, assertEquals } from 'jsr:@std/assert@1'
import { GUIDES, guidesPrompt, pickGuide } from './guides.ts'

Deno.test('a reply naming a guide gets its steps and loses the marker', () => {
  const { text, steps } = pickGuide('Here is how to start one.\n[guide: start-channel]')
  assertEquals(text, 'Here is how to start one.')
  assertEquals(steps, GUIDES['start-channel'].steps)
  assert(steps.length > 0)
})

Deno.test('the marker is found in any case and spacing', () => {
  const { text, steps } = pickGuide('Do this.\n  [Guide:delete-account]  ')
  assertEquals(text, 'Do this.')
  assertEquals(steps, GUIDES['delete-account'].steps)
})

Deno.test('an unknown guide shows no pictures', () => {
  const { text, steps } = pickGuide('Sure.\n[guide: hack-the-server]')
  assertEquals(text, 'Sure.')
  assertEquals(steps, [])
})

Deno.test('a reply without a marker is unchanged', () => {
  assertEquals(pickGuide('Hi! How can I help?'), { text: 'Hi! How can I help?', steps: [] })
})

Deno.test('every step picture is in its own guide folder', () => {
  for (const [id, g] of Object.entries(GUIDES)) {
    assert(g.steps.length > 0 && g.steps.length <= 8, id)
    g.steps.forEach((s, i) => assertEquals(s.image, `guides/${id}/${i + 1}.png`))
    for (const s of g.steps) assert(s.caption.length > 0 && s.caption.length <= 120, `${id}: ${s.caption}`)
  }
})

Deno.test('the prompt lists every guide', () => {
  const prompt = guidesPrompt()
  for (const [id, g] of Object.entries(GUIDES)) assert(prompt.includes(`${id}: ${g.title}`), id)
  assert(prompt.includes('[guide: '))
})

Deno.test('starting a channel is three steps: the channel, the ID, then send', () => {
  assertEquals(GUIDES['start-channel'].steps.map((s) => s.caption), [
    'Chats ⋯ → Channels → Apply for a channel',
    "Fill in your channel: name, type, what you'll post and why",
    'Add your ID, tick the box and tap Send',
  ])
})

Deno.test('no guide shows a page that was removed', () => {
  for (const id of ['buy-stars', 'withdraw-stars']) assert(!(id in GUIDES), id)
})

Deno.test('getting Verified shows the Free Verified page, never a payment', () => {
  const captions = GUIDES['get-verified'].steps.map((s) => s.caption)
  assertEquals(captions.length, 2)
  assert(captions[0].includes('Free Verified'))
  assert(!/star|esewa|pay|wallet/i.test(captions.join(' ')))
})
