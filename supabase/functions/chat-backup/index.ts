import { withSupabase } from 'npm:@supabase/server@1'
import { createClient } from 'npm:@supabase/supabase-js@2'
import { AwsClient } from 'npm:aws4fetch@1'
import { objectUrl, signedUrl, uploadHeaders } from '../media-link/r2.ts'
import { ownBackup } from './paths.ts'

// Short-lived links for a person's encrypted chat backup in R2. The database decides; this function only signs.
// The backup is encrypted on the phone, and useless without the share the database gives only for the right PIN.
const LIFETIME_SECONDS = 600

const fail = (status: number, error: string) => Response.json({ error }, { status })

function r2() {
  const account = Deno.env.get('R2_ACCOUNT_ID')
  const accessKeyId = Deno.env.get('R2_ACCESS_KEY_ID')
  const secretAccessKey = Deno.env.get('R2_SECRET_ACCESS_KEY')
  const bucket = Deno.env.get('R2_BUCKET')
  if (!account || !accessKeyId || !secretAccessKey || !bucket) return null
  return {
    client: new AwsClient({ accessKeyId, secretAccessKey, service: 's3', region: 'auto' }),
    url: (path: string) => objectUrl(account, bucket, path),
  }
}

function refusal(message: string | undefined): Response {
  for (const code of ['invalid_backup', 'too_large']) if (message?.includes(code)) return fail(400, code)
  if (message?.includes('not_found')) return fail(404, 'not_found')
  console.error('chat-backup', message)
  return fail(500, 'check_failed')
}

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    const uid = ctx.userClaims?.id
    if (!uid) return fail(401, 'not_signed_in')
    const body = await req.json().catch(() => null)
    const store = r2()
    if (!store) return fail(503, 'storage_not_configured')

    if (body?.action === 'upload') {
      const size = body?.size
      if (!Number.isSafeInteger(size)) return fail(400, 'invalid_backup')
      const { data: path, error } = await ctx.supabase.rpc('backup_upload', { size })
      if (error) return refusal(error.message)
      return Response.json({ path, url: await signedUrl(store.client, store.url(path), 'PUT', LIFETIME_SECONDS, uploadHeaders(size)) })
    }

    if (body?.action === 'saved') {
      const path = body?.path
      if (!ownBackup(path, uid)) return fail(400, 'invalid_backup')
      const head = await store.client.fetch(store.url(path), {
        method: 'HEAD',
        signal: AbortSignal.timeout(15_000),
      }).catch(() => null)
      if (!head) return fail(502, 'storage_unreachable')
      await head.body?.cancel().catch(() => {})
      if (head.status === 404) return fail(404, 'not_uploaded')
      if (!head.ok) return fail(502, 'storage_unreachable')
      const rawLength = head.headers.get('content-length')?.trim() ?? ''
      const size = /^\d+$/.test(rawLength) ? Number(rawLength) : NaN
      if (!Number.isSafeInteger(size) || size < 1) return fail(502, 'storage_unreachable')
      const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
        auth: { persistSession: false },
      })
      const { data, error } = await admin.rpc('backup_saved', { uid, path, size })
      if (error) return refusal(error.message)
      if (data !== true) return fail(400, 'invalid_backup')
      return Response.json({ ok: true })
    }

    if (body?.action === 'download') {
      const { data: path, error } = await ctx.supabase.rpc('backup_file')
      if (error) return refusal(error.message)
      return Response.json({ url: await signedUrl(store.client, store.url(path), 'GET', LIFETIME_SECONDS) })
    }

    return fail(400, 'unknown_action')
  }),
}
