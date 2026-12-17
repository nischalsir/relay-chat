import { withSupabase } from 'npm:@supabase/server@1'

// Deletes the caller's account: it is deactivated now and erased after 15 days by the daily purge-deactivated job
// (see purge.ts). Signing in before then shows the reactivation screen. Needs a fresh sign-in (password,
// passkey/webauthn, or otp) in the last 10 minutes.
const RECENT_SECONDS = 600
const INTERACTIVE_METHODS = new Set(['password', 'webauthn', 'passkey', 'otp', 'email'])

type Amr = { method: string; timestamp: number }

const fail = (status: number, error: string) => Response.json({ error }, { status })

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    const id = ctx.userClaims?.id
    if (!id) return fail(401, 'not_signed_in')

    const amr = (ctx.jwtClaims?.amr ?? []) as Amr[]
    const timestamps = amr
      .filter((a) => INTERACTIVE_METHODS.has(a?.method) && typeof a?.timestamp === 'number' && Number.isFinite(a.timestamp))
      .map((a) => a.timestamp)
    const newest = timestamps.length > 0 ? Math.max(...timestamps) : 0
    const age = Date.now() / 1000 - newest
    if (!(age >= 0 && age <= RECENT_SECONDS)) return fail(403, 'requires_recent_login')

    // The session may already be revoked while its token is still valid.
    const token = (req.headers.get('Authorization') ?? '').replace(/^Bearer /i, '')
    const admin = ctx.supabaseAdmin
    const { data: live, error: liveError } = await admin.auth.getUser(token)
    if (liveError || live.user?.id !== id) return fail(401, 'not_signed_in')

    // Deactivate: the profile shows the username only and the account can do nothing but reactivate.
    const { data: purgeAt, error: deactivateError } = await admin.rpc('deactivate', { uid: id })
    if (deactivateError || typeof purgeAt !== 'string') return fail(500, 'delete_failed')
    await admin.auth.admin.signOut(token, 'global').catch(() => {})

    return Response.json({ ok: true, purgeAt })
  }),
}
