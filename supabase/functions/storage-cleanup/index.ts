import { createClient } from 'npm:@supabase/supabase-js@2'
import { AwsClient } from 'npm:aws4fetch@1'
import { sameSecret } from '../push-dispatch/fcm.ts'
import { objectUrl } from '../media-link/r2.ts'
import { channelFiles, idPaths, type Queued, split } from './cleanup.ts'

// Removes files that are no longer wanted: delivered, unsent, 30 days old, or uploaded and never sent. New files are
// in Cloudflare R2; older ones in Supabase Storage. Called by the database on a schedule.
Deno.serve(async (req) => {
  if (req.method !== 'POST') return new Response('method_not_allowed', { status: 405 })
  const expected = Deno.env.get('STORAGE_CLEANUP_SECRET') ?? Deno.env.get('PUSH_HOOK_SECRET') ?? ''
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
  if (r2.length > 0) {
    if (!account || !keyId || !secret || !bucket) {
      console.error('storage-cleanup r2 not configured', { pending: r2.length })
      hadError = true
    } else {
      const client = new AwsClient({ accessKeyId: keyId, secretAccessKey: secret, service: 's3', region: 'auto' })
      for (let i = 0; i < r2.length; i += 10) {
        const batch = r2.slice(i, i + 10)
        const results = await Promise.all(batch.map(async (path) => {
          const response = await client.fetch(objectUrl(account, bucket, path), {
            method: 'DELETE',
            signal: AbortSignal.timeout(15_000),
          }).catch(() => null)
          await response?.body?.cancel().catch(() => {})
          // Already gone counts as removed.
          if (response && (response.ok || response.status === 404)) return path
          console.error('storage-cleanup r2 delete failed', { path, status: response?.status ?? 'network' })
          hadError = true
          return null
        }))
        removed.push(...results.filter((p): p is string => p !== null))
      }
    }
  }

  // Channel applicants' ID photos: queued once an application is decided, or unused for a day.
  const idsRemoved = await removeIdPhotos(db)
  // Photos and covers of deleted channels, or replaced ones.
  const channelsRemoved = await removeChannelFiles(db)

  if (removed.length > 0) {
    const { error: markError } = await db.rpc('files_removed', { paths: removed })
    if (markError) {
      console.error('storage-cleanup files_removed failed', markError)
      return Response.json({ error: 'mark_failed', removed: removed.length }, { status: 500 })
    }
  }
  if (hadError && removed.length === 0) return Response.json({ error: 'remove_failed' }, { status: 500 })
  return Response.json({ removed: removed.length, ids: idsRemoved, channels: channelsRemoved, partial: hadError })
})

// Errors are logged and leave the queue as it is, to try again next time.
// deno-lint-ignore no-explicit-any
async function removeIdPhotos(db: any): Promise<number> {
  const { data, error } = await db.rpc('id_files_to_remove', { batch: 200 })
  if (error) {
    console.error('storage-cleanup id list failed', error)
    return 0
  }
  const paths = idPaths((data ?? []) as { path: string }[])
  if (paths.length === 0) return 0
  const { error: removeError } = await db.storage.from('relay-ids').remove(paths)
  if (removeError) {
    console.error('storage-cleanup id remove failed', removeError)
    return 0
  }
  const { error: markError } = await db.rpc('id_files_removed', { paths })
  if (markError) console.error('storage-cleanup id_files_removed failed', markError)
  return paths.length
}

// deno-lint-ignore no-explicit-any
async function removeChannelFiles(db: any): Promise<number> {
  const { data, error } = await db.rpc('channel_files_to_remove', { batch: 200 })
  if (error) {
    console.error('storage-cleanup channel list failed', error)
    return 0
  }
  let removed = 0
  for (const [bucket, paths] of Object.entries(channelFiles((data ?? []) as { bucket: string; path: string }[]))) {
    if (paths.length === 0) continue
    const { error: removeError } = await db.storage.from(bucket).remove(paths)
    if (removeError) console.error('storage-cleanup channel remove failed', { bucket, removeError })
    else removed += paths.length
  }
  return removed
}
