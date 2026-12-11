import { createClient } from 'npm:@supabase/supabase-js@2'
import { AwsClient } from 'npm:aws4fetch@1'
import { sameSecret } from '../push-dispatch/fcm.ts'
import { objectUrl } from '../media-link/r2.ts'
import { type Queued, split } from './cleanup.ts'

// Removes files that are no longer wanted: delivered, unsent, 30 days old, or uploaded and never sent. New files are
// in Cloudflare R2; older ones in Supabase Storage. Called by the database on a schedule.
Deno.serve(async (req) => {
  const expected = Deno.env.get('PUSH_HOOK_SECRET') ?? ''
  if (expected.length < 32 || !(await sameSecret(req.headers.get('x-hook-secret') ?? '', expected))) {
    return new Response('forbidden', { status: 403 })
  }
  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })
  const { data, error } = await db.rpc('files_to_remove', { batch: 200 })
  if (error) return Response.json({ error: 'list_failed' }, { status: 500 })
  const { r2, supabase } = split((data ?? []) as Queued[])
  const removed: string[] = []

  let hadError = false
  if (supabase.length > 0) {
    const { error: removeError } = await db.storage.from('chat-media').remove(supabase)
    if (removeError) {
      console.error('storage-cleanup supabase remove failed', removeError)
      hadError = true
    } else {
      removed.push(...supabase)
    }
  }

  // Without the R2 keys, R2 files stay queued until they are set.
  const account = Deno.env.get('R2_ACCOUNT_ID')
  const keyId = Deno.env.get('R2_ACCESS_KEY_ID')
  const secret = Deno.env.get('R2_SECRET_ACCESS_KEY')
  const bucket = Deno.env.get('R2_BUCKET')
  if (r2.length > 0 && account && keyId && secret && bucket) {
    const client = new AwsClient({ accessKeyId: keyId, secretAccessKey: secret, service: 's3', region: 'auto' })
    for (let i = 0; i < r2.length; i += 10) {
      const batch = r2.slice(i, i + 10)
      const results = await Promise.all(batch.map(async (path) => {
        const response = await client.fetch(objectUrl(account, bucket, path), { method: 'DELETE' }).catch(() => null)
        await response?.body?.cancel().catch(() => {})
        // Already gone counts as removed.
        return response && (response.ok || response.status === 404) ? path : null
      }))
      removed.push(...results.filter((p): p is string => p !== null))
    }
  }

  if (removed.length > 0) await db.rpc('files_removed', { paths: removed })
  if (hadError && removed.length === 0) return Response.json({ error: 'remove_failed' }, { status: 500 })
  return Response.json({ removed: removed.length, partial: hadError })
})
