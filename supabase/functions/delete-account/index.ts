import { withSupabase } from 'npm:@supabase/server@1'

// Deletes the caller's account. Needs a fresh sign-in (password, passkey/webauthn, or otp) in the last 10 minutes.
const RECENT_SECONDS = 600
const INTERACTIVE_METHODS = new Set(['password', 'webauthn', 'passkey', 'otp', 'email'])
const USER_BUCKETS = ['avatars', 'covers', 'highlights', 'relay-receipts']

type Amr = { method: string; timestamp: number }

const fail = (status: number, error: string) => Response.json({ error }, { status })

async function purgeFolder(
  admin: { storage: { from: (bucket: string) => { list: (p: string, o?: { limit?: number }) => Promise<{ data: Array<{ name: string; id: string | null }> | null; error: unknown }>; remove: (paths: string[]) => Promise<{ error: unknown }> } } },
  bucket: string,
  prefix: string,
  depth = 0,
): Promise<boolean> {
  if (depth > 4) return true
  const seen = new Set<string>()
  for (let rounds = 0; rounds < 50; rounds++) {
    const { data, error } = await admin.storage.from(bucket).list(prefix, { limit: 100 })
    if (error) return false
    if (!data || data.length === 0) return true
    const files: string[] = []
    const folders: string[] = []
    for (const entry of data) {
      if (!entry.name || seen.has(entry.name)) continue
      seen.add(entry.name)
      const full = `${prefix}/${entry.name}`
      if (entry.id === null) folders.push(full)
      else files.push(full)
    }
    for (const sub of folders) {
      if (!(await purgeFolder(admin, bucket, sub, depth + 1))) return false
    }
    if (files.length === 0) return true
    const { error: removeError } = await admin.storage.from(bucket).remove(files)
    if (removeError) return false
  }
  return true
}

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    const id = ctx.userClaims?.id
    if (!id) return fail(401, 'not_signed_in')

    const amr = (ctx.jwtClaims?.amr ?? []) as Amr[]
    const newest = Math.max(0, ...amr.filter((a) => INTERACTIVE_METHODS.has(a?.method)).map((a) => a.timestamp))
    if (Date.now() / 1000 - newest > RECENT_SECONDS) return fail(403, 'requires_recent_login')

    // The session may already be revoked while its token is still valid.
    const token = (req.headers.get('Authorization') ?? '').replace(/^Bearer /i, '')
    const admin = ctx.supabaseAdmin
    const { data: live, error: liveError } = await admin.auth.getUser(token)
    if (liveError || live.user?.id !== id) return fail(401, 'not_signed_in')

    for (const bucket of USER_BUCKETS) {
      const ok = await purgeFolder(admin, bucket, id)
      if (!ok && bucket === 'avatars') return fail(500, 'storage_failed')
    }

    const { error: signOutError } = await admin.auth.admin.signOut(token, 'global')
    if (signOutError) return fail(500, 'sign_out_failed')
    const { error: deleteError } = await admin.auth.admin.deleteUser(id)
    if (deleteError) return fail(500, 'delete_failed')
    return Response.json({ ok: true })
  }),
}
