import { cardLink, cleanName, qrRows, shownDesign } from './card.ts'

const same = (a: unknown, b: unknown) => {
  if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${JSON.stringify(a)} != ${JSON.stringify(b)}`)
}

Deno.test('usernames are cleaned like the app does', () => {
  same(cleanName(' @Maggie_1 '), 'maggie_1')
  same(cleanName('ab'), null)
  same(cleanName('bad-name'), null)
  same(cleanName(null), null)
})

Deno.test('the QR holds the public card link', () => {
  same(cardLink('maggie'), 'https://relay-chat-1fg.pages.dev/u/maggie')
})

Deno.test('unknown designs fall back to mint', () => {
  same(shownDesign('gold'), 'gold')
  same(shownDesign('aurora'), 'aurora')
  same(shownDesign('goldholo'), 'goldholo')
  same(shownDesign('nebula'), 'mint')
  same(shownDesign(null), 'mint')
})

Deno.test('modules become rows', () => {
  same(qrRows({ size: 2, data: [1, 0, 0, 1] }), ['10', '01'])
})
