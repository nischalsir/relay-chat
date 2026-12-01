import { withSupabase } from 'npm:@supabase/server@1'

// Deletes the caller's account. Needs a sign-in (not just a token refresh) in the last 10 minutes.
const RECENT_SECONDS = 600

type Amr = { method: string; timestamp: number }

const fail = (status: number, error: string) => Response.json({ error }, { status })

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    const id = ctx.userClaims?.id
    if (!id) return fail(401, 'not_signed_in')

    const amr = (ctx.jwtClaims?.amr ?? []) as Amr[]
    const newest = Math.max(0, ...amr.filter((a) => a?.method === 'password').map((a) => a.timestamp))
    if (Date.now() / 1000 - newest > RECENT_SECONDS) return fail(403, 'requires_recent_login')

    // The session may already be revoked while its token is still valid.
    const token = (req.headers.get('Authorization') ?? '').replace(/^Bearer /i, '')
    const admin = ctx.supabaseAdmin
    const { data: live, error: liveError } = await admin.auth.getUser(token)
    if (liveError || live.user?.id !== id) return fail(401, 'not_signed_in')

    for (;;) {
      const { data, error } = await admin.storage.from('avatars').list(id, { limit: 100 })
      if (error) return fail(500, 'storage_failed')
      if (data.length === 0) break
      const { error: removeError } = await admin.storage.from('avatars').remove(data.map((f) => `${id}/${f.name}`))
      if (removeError) return fail(500, 'storage_failed')
    }

    const { error: signOutError } = await admin.auth.admin.signOut(token, 'global')
    if (signOutError) return fail(500, 'sign_out_failed')
    const { error: deleteError } = await admin.auth.admin.deleteUser(id)
    if (deleteError) return fail(500, 'delete_failed')
    return Response.json({ ok: true })
  }),
}
