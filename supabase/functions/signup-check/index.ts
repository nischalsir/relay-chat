import { Webhook } from 'npm:standardwebhooks@1.0.0'
import { hookAnswer, tokenOf, verify } from './check.ts'

// Supabase Auth's "before user created" hook. A new account needs a pass from the Cloudflare Turnstile check that
// the app shows on its sign-up screen. Signing in is not affected.
Deno.serve(async (req) => {
  if (req.method !== 'POST') return new Response('method_not_allowed', { status: 405 })
  const hookSecret = Deno.env.get('SIGNUP_HOOK_SECRET')
  if (!hookSecret) {
    console.error('signup-check: SIGNUP_HOOK_SECRET is not set')
    return new Response('unauthorized', { status: 401 })
  }
  const body = await req.text()
  let event: { metadata?: { ip_address?: string } }
  try {
    event = new Webhook(hookSecret.replace('v1,whsec_', '')).verify(body, Object.fromEntries(req.headers)) as typeof event
  } catch {
    return new Response('not from Supabase Auth', { status: 401 })
  }
  const turnstileSecret = Deno.env.get('TURNSTILE_SECRET')
  if (!turnstileSecret) {
    console.error('signup-check: TURNSTILE_SECRET is not set')
    return hookAnswer({ ok: false, reason: 'unreachable' })
  }
  const verdict = await verify(tokenOf(event), turnstileSecret, event.metadata?.ip_address)
  if (!verdict.ok) console.log('signup-check: refused,', verdict.reason)
  return hookAnswer(verdict)
})
