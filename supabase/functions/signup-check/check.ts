// The decision for one sign-up: does Cloudflare say this token is a fresh pass from the Relay sign-up check?

export const SITEVERIFY = 'https://challenges.cloudflare.com/turnstile/v0/siteverify'
export const HOSTNAME = 'relay-chat-1fg.pages.dev'

export type Verdict = { ok: true } | { ok: false; reason: 'missing' | 'failed' | 'unreachable' }

type Fetch = (url: string, init: RequestInit) => Promise<Response>

/** The token the app put in the sign-up's metadata, if it is a plausible one. */
export function tokenOf(event: unknown): string | null {
  const token = (event as { user?: { user_metadata?: { turnstile?: unknown } } })?.user?.user_metadata?.turnstile
  return typeof token === 'string' && token.length > 0 && token.length <= 2048 ? token : null
}

export async function verify(token: string | null, secret: string, ip: string | undefined, fetcher: Fetch = fetch): Promise<Verdict> {
  if (!token) return { ok: false, reason: 'missing' }
  const form = new URLSearchParams({ secret, response: token })
  if (ip) form.set('remoteip', ip)
  const response = await fetcher(SITEVERIFY, {
    method: 'POST',
    body: form,
    signal: AbortSignal.timeout(4_000),
  }).catch(() => null)
  if (!response || !response.ok) {
    await response?.body?.cancel().catch(() => {})
    return { ok: false, reason: 'unreachable' }
  }
  const answer = await response.json().catch(() => null) as
    | { success?: boolean; action?: string; hostname?: string }
    | null
  if (!answer) return { ok: false, reason: 'unreachable' }
  if (answer.success === true && answer.action === 'signup' && answer.hostname === HOSTNAME) return { ok: true }
  return { ok: false, reason: 'failed' }
}

/** What Supabase Auth expects back: nothing to let the sign-up through, an error to stop it. */
export function hookAnswer(verdict: Verdict): Response {
  if (verdict.ok) return Response.json({})
  const message = verdict.reason === 'unreachable' ? 'human_check_unavailable' : 'human_check_failed'
  return Response.json({ error: { http_code: verdict.reason === 'unreachable' ? 503 : 400, message } })
}
