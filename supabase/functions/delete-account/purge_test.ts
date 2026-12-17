import { purgeAll } from './purge.ts'

const same = (got: unknown, want: unknown) => {
  if (JSON.stringify(got) !== JSON.stringify(want)) throw new Error(`${JSON.stringify(got)} != ${JSON.stringify(want)}`)
}

Deno.test('erases each due account', async () => {
  same(await purgeAll(['a', 'b'], () => Promise.resolve(true)), { erased: ['a', 'b'], failed: [] })
})

Deno.test('one failure does not stop the rest', async () => {
  same(await purgeAll(['a', 'b'], (id) => Promise.resolve(id !== 'a')), { erased: ['b'], failed: ['a'] })
})

Deno.test('a throwing eraser counts as failed', async () => {
  const eraser = (id: string) => id === 'a' ? Promise.reject(new Error('boom')) : Promise.resolve(true)
  same(await purgeAll(['a', 'b'], eraser), { erased: ['b'], failed: ['a'] })
})
