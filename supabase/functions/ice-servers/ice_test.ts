import { usable } from './ice.ts'

Deno.test('port 53 is left out and one server is accepted like many', () => {
  const got = usable({ urls: ['turn:a:3478?transport=udp', 'turn:a:53?transport=udp', 'stun:a:53', 'turns:a:5349'], username: 'u' })
  if (JSON.stringify(got) !== JSON.stringify([{ urls: ['turn:a:3478?transport=udp', 'turns:a:5349'], username: 'u' }])) {
    throw new Error(JSON.stringify(got))
  }
})

Deno.test('a server with nothing left is dropped', () => {
  if (usable([{ urls: 'stun:a:53' }]).length !== 0) throw new Error()
})
