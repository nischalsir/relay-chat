import { split } from './cleanup.ts'

Deno.test('files are grouped by where they are kept', () => {
  const got = split([
    { path: 'a', store: 'r2' },
    { path: 'b', store: 'supabase' },
    { path: 'c', store: 'r2' },
    { path: 'd', store: 'somewhere' },
  ])
  if (JSON.stringify(got) !== JSON.stringify({ r2: ['a', 'c'], supabase: ['b'] })) throw new Error(JSON.stringify(got))
})

Deno.test('nothing to do is nothing', () => {
  const got = split([])
  if (got.r2.length !== 0 || got.supabase.length !== 0) throw new Error(JSON.stringify(got))
})
