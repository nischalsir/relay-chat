import { buildMessage, sameSecret, signedAssertion } from './fcm.ts'

function equal(a: unknown, b: unknown) {
  if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${JSON.stringify(a)} != ${JSON.stringify(b)}`)
}

const push = (kind: 'message' | 'unsent' | 'read' | 'call' | 'call_over' | 'friend' | 'update') => ({
  id: 1, kind, recipient_id: 'r', payload: { conversationId: 'c', preview: 'hi' }, fids: [],
})

Deno.test('only new messages are high priority', () => {
  equal(buildMessage(push('message'), 'f').android.priority, 'HIGH')
  equal(buildMessage(push('unsent'), 'f').android.priority, 'NORMAL')
  equal(buildMessage(push('read'), 'f').android.priority, 'NORMAL')
})

Deno.test('a friend request shows at once', () => {
  equal(buildMessage(push('friend'), 'f').android.priority, 'HIGH')
  equal(buildMessage(push('update'), 'f').android.priority, 'HIGH')
})

Deno.test('a call rings at once or not at all', () => {
  equal(buildMessage(push('call'), 'f').android, { priority: 'HIGH', ttl: '45s' })
  equal(buildMessage(push('call_over'), 'f').android.priority, 'HIGH')
})

Deno.test('targets the installation and names the account', () => {
  const message = buildMessage(push('message'), 'f')
  equal(message.fid, 'f')
  equal(message.data.account, 'r')
  equal('notification' in message, false)
})

Deno.test('every data value is a string', () => {
  const odd = { ...push('message'), payload: { n: 5 as unknown as string, gone: null as unknown as string } }
  const data = buildMessage(odd, 'f').data
  equal(data.n, '5')
  equal('gone' in data, false)
})

Deno.test('secrets', async () => {
  equal(await sameSecret('abc', 'abc'), true)
  equal(await sameSecret('abc', 'abd'), false)
  equal(await sameSecret('', 'abc'), false)
})

Deno.test('the assertion verifies and asks only for messaging', async () => {
  const algorithm = { name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }
  const pair = await crypto.subtle.generateKey(algorithm, true, ['sign', 'verify'])
  const der = new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey))
  const pem = `-----BEGIN PRIVATE KEY-----\n${btoa(String.fromCharCode(...der)).replace(/(.{64})/g, '$1\n')}\n-----END PRIVATE KEY-----\n`
  const jwt = await signedAssertion({ client_email: 'x@y', private_key: pem, project_id: 'p' }, 1000)
  const [h, b, s] = jwt.split('.')
  const bytes = (t: string) => Uint8Array.from(atob(t.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0))
  equal(await crypto.subtle.verify(algorithm.name, pair.publicKey, bytes(s), new TextEncoder().encode(`${h}.${b}`)), true)
  const claims = JSON.parse(new TextDecoder().decode(bytes(b)))
  equal(claims.scope, 'https://www.googleapis.com/auth/firebase.messaging')
  equal(claims.exp - claims.iat, 3600)
})
