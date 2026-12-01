import { createClient } from 'npm:@supabase/supabase-js@2'
import { sameSecret } from '../push-dispatch/fcm.ts'

// Removes files of unsent messages and uploads that were never sent. Called by the database on a schedule.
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
  const paths = (data ?? []) as string[]
  if (paths.length === 0) return Response.json({ removed: 0 })
  const { error: removeError } = await db.storage.from('chat-media').remove(paths)
  if (removeError) return Response.json({ error: 'remove_failed' }, { status: 500 })
  await db.rpc('files_removed', { paths })
  return Response.json({ removed: paths.length })
})
