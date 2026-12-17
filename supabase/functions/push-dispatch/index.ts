import { createClient } from 'npm:@supabase/supabase-js@2'
import { accessToken, buildMessage, clearAccessTokenCache, type Push, sameSecret } from './fcm.ts'

// Called by the database after a push is queued, and by its sweep. Sends to Firebase Cloud Messaging.
const BATCH = 50
const CONCURRENCY = 10

Deno.serve(async (req) => {
  if (req.method !== 'POST') return new Response('method_not_allowed', { status: 405 })
  const expected = Deno.env.get('PUSH_HOOK_SECRET') ?? ''
  if (expected.length < 32 || !(await sameSecret(req.headers.get('x-hook-secret') ?? '', expected))) {
    return new Response('forbidden', { status: 403 })
  }
  const account = Deno.env.get('FCM_SERVICE_ACCOUNT')
  if (!account) return Response.json({ error: 'not_configured' }, { status: 503 })
  let key: { client_email: string; private_key: string; project_id: string }
  try {
    key = JSON.parse(account)
  } catch {
    console.error('push-dispatch: invalid FCM_SERVICE_ACCOUNT json')
    return Response.json({ error: 'not_configured' }, { status: 503 })
  }

  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })
  const { data, error } = await db.rpc('claim_pushes', { batch: BATCH })
  if (error) return Response.json({ error: 'claim_failed' }, { status: 500 })
  const pushes = (data ?? []) as Push[]
  if (pushes.length === 0) return Response.json({ sent: 0 })

  let token: string
  try {
    token = await accessToken(key)
  } catch (err) {
    console.error('push-dispatch: oauth token failed', err)
    return Response.json({ error: 'token_failed' }, { status: 502 })
  }

  let sent = 0
  for (let i = 0; i < pushes.length; i += CONCURRENCY) {
    const chunk = pushes.slice(i, i + CONCURRENCY)
    await Promise.allSettled(chunk.map(async (push) => {
      const gone: string[] = []
      let retry = false
      await Promise.allSettled(push.fids.map(async (fid) => {
        const response = await fetch(`https://fcm.googleapis.com/v1/projects/${key.project_id}/messages:send`, {
          method: 'POST',
          headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
          body: JSON.stringify({ message: buildMessage(push, fid) }),
          signal: AbortSignal.timeout(15_000),
        }).catch(() => null)
        if (response?.ok) {
          sent++
          await response.body?.cancel().catch(() => {})
          return
        }
        const status = response?.status
        if (status === 404) {
          gone.push(fid)
          await response?.body?.cancel().catch(() => {})
          return
        }
        if (status === 400 || status === 403) {
          const text = await response?.text().catch(() => '') ?? ''
          if (/UNREGISTERED|SENDER_ID_MISMATCH/i.test(text) || (/INVALID_ARGUMENT/i.test(text) && /registration token/i.test(text))) gone.push(fid)
          console.error('fcm', push.kind, status)
          return
        }
        if (status === 401) {
          clearAccessTokenCache()
          retry = true
        } else if (response === null || status === 429 || (status !== undefined && status >= 500)) {
          retry = true
        }
        console.error('fcm', push.kind, status ?? 'network')
        await response?.body?.cancel().catch(() => {})
      }))
      if (!retry) {
        const { error: finErr } = await db.rpc('finish_push', { push_id: push.id, gone_fids: gone })
        if (finErr) console.error('push-dispatch finish_push failed', push.id, finErr)
      }
    }))
  }
  return Response.json({ taken: pushes.length, sent })
})
