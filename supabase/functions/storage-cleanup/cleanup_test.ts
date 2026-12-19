import { channelFiles, idPaths, split } from './cleanup.ts'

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

Deno.test('ID photo paths: only <uuid>/<uuid>.webp', () => {
  const good = '00000000-0000-0000-0000-0000000009a1/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.webp'
  const got = idPaths([{ path: good }, { path: '../x' }, { path: 'a/b.png' }, { path: '' }, { path: good + '/x' }])
  if (JSON.stringify(got) !== JSON.stringify([good])) throw new Error(JSON.stringify(got))
})

Deno.test('channel files: only channels/<uuid>/<uuid>.webp, by bucket', () => {
  const photo = 'channels/00000000-0000-0000-0000-0000000009a1/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.webp'
  const person = '00000000-0000-0000-0000-0000000009a1/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.webp'
  const got = channelFiles([
    { bucket: 'avatars', path: photo },
    { bucket: 'covers', path: photo },
    { bucket: 'avatars', path: person },
    { bucket: 'chat-media', path: photo },
    { bucket: 'covers', path: photo + '/../x' },
  ])
  if (JSON.stringify(got) !== JSON.stringify({ avatars: [photo], covers: [photo] })) throw new Error(JSON.stringify(got))
})
