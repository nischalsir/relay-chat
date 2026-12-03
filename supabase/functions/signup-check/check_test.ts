import { assertEquals } from 'jsr:@std/assert@1'
import { HOSTNAME, hookAnswer, tokenOf, verify } from './check.ts'

const answering = (body: unknown, status = 200) => (_url: string, _init: RequestInit) =>
  Promise.resolve(new Response(JSON.stringify(body), { status }))

Deno.test('the token comes from the sign-up metadata', () => {
  assertEquals(tokenOf({ user: { user_metadata: { turnstile: 'abc' } } }), 'abc')
  assertEquals(tokenOf({ user: { user_metadata: {} } }), null)
  assertEquals(tokenOf({ user: { user_metadata: { turnstile: 5 } } }), null)
  assertEquals(tokenOf({ user: { user_metadata: { turnstile: 'x'.repeat(3000) } } }), null)
  assertEquals(tokenOf(null), null)
})

Deno.test('a pass for the sign-up check on the Relay site lets the account in', async () => {
  const ok = await verify('t', 's', '1.2.3.4', answering({ success: true, action: 'signup', hostname: HOSTNAME }))
  assertEquals(ok, { ok: true })
})

Deno.test('no token, a failed check, another action or another site is refused', async () => {
  assertEquals(await verify(null, 's', undefined, answering({ success: true })), { ok: false, reason: 'missing' })
  assertEquals(await verify('t', 's', undefined, answering({ success: false })), { ok: false, reason: 'failed' })
  assertEquals(await verify('t', 's', undefined, answering({ success: true, action: 'login', hostname: HOSTNAME })), { ok: false, reason: 'failed' })
  assertEquals(await verify('t', 's', undefined, answering({ success: true, action: 'signup', hostname: 'evil.example' })), { ok: false, reason: 'failed' })
})

Deno.test('Cloudflare not answering is told apart from a failed check', async () => {
  assertEquals(await verify('t', 's', undefined, answering({}, 500)), { ok: false, reason: 'unreachable' })
  assertEquals(await verify('t', 's', undefined, () => Promise.reject(new Error('down'))), { ok: false, reason: 'unreachable' })
})

Deno.test('the secret, the token and the address are what Cloudflare is asked about', async () => {
  let sent = ''
  await verify('tok', 'sec', '9.9.9.9', (_url, init) => {
    sent = String(init.body)
    return Promise.resolve(new Response(JSON.stringify({ success: true, action: 'signup', hostname: HOSTNAME })))
  })
  assertEquals(new URLSearchParams(sent).get('secret'), 'sec')
  assertEquals(new URLSearchParams(sent).get('response'), 'tok')
  assertEquals(new URLSearchParams(sent).get('remoteip'), '9.9.9.9')
})

Deno.test('the hook answer lets through or stops the sign-up', async () => {
  assertEquals(await hookAnswer({ ok: true }).json(), {})
  assertEquals(await hookAnswer({ ok: false, reason: 'failed' }).json(), { error: { http_code: 400, message: 'human_check_failed' } })
  assertEquals(await hookAnswer({ ok: false, reason: 'unreachable' }).json(), { error: { http_code: 503, message: 'human_check_unavailable' } })
})
