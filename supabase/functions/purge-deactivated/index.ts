import { createClient } from 'npm:@supabase/supabase-js@2'
import { sameSecret } from '../push-dispatch/fcm.ts'
import { eraseAccount, purgeAll } from '../delete-account/purge.ts'

// Erases accounts whose 15 days after deleting are up. Called once a day by the database (private.poke_purge) with
// its own secret, like storage-cleanup; no user can call it.
Deno.serve(async (req) => {
  if (req.method !== 'POST') return new Response('method_not_allowed', { status: 405 })
  const expected = Deno.env.get('STORAGE_CLEANUP_SECRET') ?? Deno.env.get('PUSH_HOOK_SECRET') ?? ''
  if (expected.length < 32 || !(await sameSecret(req.headers.get('x-hook-secret') ?? '', expected))) {
    return new Response('forbidden', { status: 403 })
  }
  const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })
  const { data, error } = await admin.rpc('purge_due', { batch: 50 })
  if (error) return Response.json({ error: 'list_failed' }, { status: 500 })
  const ids = ((data ?? []) as unknown[]).filter((id): id is string => typeof id === 'string')
  const result = await purgeAll(ids, (id) => eraseAccount(admin, id))
  if (result.failed.length > 0) console.error('purge-deactivated: some accounts stay due', result.failed)
  return Response.json(result)
})
