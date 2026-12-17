import { withSupabase } from 'npm:@supabase/server@1'
import { createClient } from 'npm:@supabase/supabase-js@2'
import { AwsClient } from 'npm:aws4fetch@1'
import { objectUrl, signedUrl, uploadHeaders, validPath } from './r2.ts'

// Short-lived links to chat files in Cloudflare R2. The database decides who may upload or download what;
// this function only signs. The R2 keys never leave the server.
const LIFETIME_SECONDS = 300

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

// The database's own words for what went wrong.
function refusal(message: string | undefined): Response {
  if (message?.includes('already_done')) return fail(400, 'invalid_media')
  for (const code of ['invalid_media', 'too_large']) if (message?.includes(code)) return fail(400, code)
  if (message?.includes('gone')) return fail(410, 'gone')
  if (message?.includes('not_found')) return fail(403, 'not_allowed')
  console.error('media-link', message)
  return fail(500, 'check_failed')
}

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    if (!ctx.userClaims?.id) return fail(401, 'not_signed_in')
    const body = await req.json().catch(() => null)
    const action = body?.action
    const path = body?.path
    if (!validPath(path)) return fail(400, 'invalid_media')
    const store = r2()
    if (!store) return fail(503, 'storage_not_configured')

    if (action === 'upload') {
      const size = body?.size
      const mime = typeof body?.mime === 'string' ? body.mime : 'application/octet-stream'
      if (!Number.isSafeInteger(size)) return fail(400, 'invalid_media')
      const { error } = await ctx.supabase.rpc('allow_upload', { path, size, mime })
      if (error) return refusal(error.message)
      return Response.json({ url: await signedUrl(store.client, store.url(path), 'PUT', LIFETIME_SECONDS, uploadHeaders(size)) })
    }

    if (action === 'done') {
      // Only the uploader may mark an upload done.
      if (path.split('/')[1] !== ctx.userClaims.id) return fail(403, 'not_allowed')
      const { error: mine } = await ctx.supabase.rpc('allow_download', { path })
      if (mine) return refusal(mine.message)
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
      const { data, error } = await admin.rpc('upload_done', { path, size })
      if (error) return refusal(error.message)
      if (data !== true) return fail(400, 'invalid_media')
      return Response.json({ ok: true })
    }

    if (action === 'download') {
      const { data, error } = await ctx.supabase.rpc('allow_download', { path })
      if (error) return refusal(error.message)
      if (data === 'supabase') return Response.json({ legacy: true })
      return Response.json({ url: await signedUrl(store.client, store.url(path), 'GET', LIFETIME_SECONDS) })
    }

    return fail(400, 'unknown_action')
  }),
}
