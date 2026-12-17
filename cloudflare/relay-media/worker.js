// relay-media: chat files and notifications, next to the R2 bucket.
//
// Files: the phone sends or fetches a chat file in one request, with its own Supabase sign-in. The database still
// decides who may do what (allow_upload, allow_download); this Worker only moves the bytes, so nothing waits for a
// signed link first. An upload is confirmed to the database with a proof only this Worker can make
// (media_upload_finished), since only the Worker knows the file really arrived and how big it is.
//
// Notifications: the database hands over pushes it has just queued (signed with the same key), and they go straight
// to Firebase. Anything that fails here is retried by the database's sweep through the push-dispatch function.
//
// Bindings: MEDIA (the R2 bucket). Vars: SUPABASE_URL, SUPABASE_KEY (the publishable key). Secrets: WORKER_KEY (shared
// with the database's vault as relay_worker_key), FCM_SERVICE_ACCOUNT (optional: without it, /push answers 503).

const UUID = '[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}'
// conversation/sender/message/file, the same shape as private.media_conversation accepts.
const PATH = new RegExp(`^${UUID}/${UUID}/${UUID}/[A-Za-z0-9._-]{1,80}$`)
const MAX_BYTES = 52428800
// A signed batch older than this is refused, so a copied request can't send the same notifications again.
const PUSH_FRESH_SECONDS = 120
const seenPushSigs = new Map()

const encoder = new TextEncoder()

export function validPath(path) {
  if (typeof path !== 'string' || !PATH.test(path)) return false
  const file = path.slice(path.lastIndexOf('/') + 1)
  return file !== '.' && file !== '..'
}

const fail = (status, error) => Response.json({ error }, { status })

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url)
    try {
      if (url.pathname === '/health') {
        const ok = Boolean(env.MEDIA && env.SUPABASE_URL && env.SUPABASE_KEY && env.WORKER_KEY)
        return new Response(ok ? 'ok' : 'misconfigured', { status: ok ? 200 : 503 })
      }
      if (url.pathname === '/push' && request.method === 'POST') return await push(request, env, ctx)
      if (url.pathname.startsWith('/media/')) {
        let path
        try {
          path = decodeURIComponent(url.pathname.slice('/media/'.length))
        } catch {
          return fail(400, 'invalid_media')
        }
        if (!validPath(path)) return fail(400, 'invalid_media')
        const auth = request.headers.get('authorization')
        if (!auth || !auth.startsWith('Bearer ')) return fail(401, 'not_signed_in')
        if (request.method === 'PUT') return await upload(request, env, path, auth)
        if (request.method === 'GET') return await download(env, path, auth)
        return fail(405, 'method_not_allowed')
      }
      return fail(404, 'not_found')
    } catch (e) {
      console.error('relay-media', url.pathname, String(e))
      return fail(500, 'failed')
    }
  },
}

// Files -------------------------------------------------------------------------------------------------------------

async function upload(request, env, path, auth) {
  if (!env.WORKER_KEY) {
    await request.body?.cancel()
    return fail(503, 'not_configured')
  }
  const size = Number(request.headers.get('content-length'))
  if (!Number.isSafeInteger(size) || size < 1) {
    await request.body?.cancel()
    return fail(400, 'invalid_media')
  }
  if (size > MAX_BYTES) {
    await request.body?.cancel()
    return fail(400, 'too_large')
  }
  const mime = (request.headers.get('content-type') || 'application/octet-stream').slice(0, 100)
  // Both at once: the database's answer and whether an earlier attempt already got the file here.
  const [allowed, here] = await Promise.all([rpc(env, 'allow_upload', { path, size, mime }, auth), env.MEDIA.head(path)])
  if (!allowed.ok) {
    await request.body?.cancel()
    // Idempotent retry by the verified owner after upload already completed.
    if (allowed.status === 400 && said(allowed, 'already_done') && here && here.size === size) return Response.json({ ok: true })
    return refusal(allowed)
  }
  let object = here && here.size === size ? here : null
  if (object) {
    await request.body?.cancel()
  } else {
    try {
      // Only guard with etagDoesNotMatch when nothing is at path yet; if a stale unfinished object has a different
      // size, overwrite it so retries with re-encoded/re-encrypted bytes succeed instead of deadlocking.
      const options = here
        ? { httpMetadata: { contentType: mime } }
        : { httpMetadata: { contentType: mime }, onlyIf: { etagDoesNotMatch: '*' } }
      object = await env.MEDIA.put(path, request.body, options)
      if (!object) object = await env.MEDIA.head(path)
    } catch (e) {
      // Usually the phone went away halfway; whatever arrived is not kept.
      console.error('put', String(e))
      return fail(400, 'incomplete')
    }
  }
  if (!object) return fail(502, 'storage_unreachable')
  const proof = await hmac(env.WORKER_KEY, `${path}:${object.size}`)
  const done = await rpc(env, 'media_upload_finished', { path, size: object.size, proof }, auth)
  if (!done.ok) return refusal(done)
  if (done.body !== true) return fail(400, 'invalid_media')
  return Response.json({ ok: true })
}

async function download(env, path, auth) {
  // Fetched while the database is asked; dropped unread if the answer is no.
  const [allowed, object] = await Promise.all([rpc(env, 'allow_download', { path }, auth), env.MEDIA.get(path)])
  if (!allowed.ok) {
    await object?.body?.cancel()
    return refusal(allowed)
  }
  // Files from before R2 are still in Supabase Storage; the phone fetches those itself.
  if (allowed.body === 'supabase') {
    await object?.body?.cancel()
    return Response.json({ legacy: true }, { status: 409 })
  }
  if (!object) return fail(404, 'not_uploaded')
  const rawType = (object.httpMetadata?.contentType || 'application/octet-stream').trim()
  const safeType = /^(text\/html|image\/svg\+xml|application\/xhtml\+xml|text\/javascript|application\/javascript)/i.test(rawType)
    ? 'application/octet-stream'
    : (rawType || 'application/octet-stream')
  return new Response(object.body, {
    headers: {
      'content-length': String(object.size),
      'content-type': safeType,
      'content-disposition': 'attachment',
      'x-content-type-options': 'nosniff',
      'cache-control': 'private, no-store',
    },
  })
}

// Notifications -----------------------------------------------------------------------------------------------------

async function push(request, env, ctx) {
  const raw = await request.text()
  const signature = request.headers.get('x-relay-sig') || ''
  if (!env.WORKER_KEY || !(await same(signature, await hmac(env.WORKER_KEY, raw)))) return new Response('forbidden', { status: 403 })
  let batch
  try {
    batch = JSON.parse(raw)
  } catch {
    return fail(400, 'invalid_json')
  }
  const nowSec = Date.now() / 1000
  const age = nowSec - Number(batch?.at)
  if (!(Math.abs(age) <= PUSH_FRESH_SECONDS)) return new Response('stale', { status: 403 })
  // Reject duplicate signed deliveries within the freshness window.
  for (const [sig, exp] of seenPushSigs) if (exp < nowSec) seenPushSigs.delete(sig)
  if (seenPushSigs.has(signature)) return new Response('duplicate', { status: 409 })
  seenPushSigs.set(signature, nowSec + 2 * PUSH_FRESH_SECONDS)

  if (!env.FCM_SERVICE_ACCOUNT) return fail(503, 'not_configured')
  let serviceAccount
  try {
    serviceAccount = JSON.parse(env.FCM_SERVICE_ACCOUNT)
  } catch {
    return fail(503, 'not_configured')
  }
  const pushes = Array.isArray(batch.pushes) ? batch.pushes : []
  // Answered at once; the sending carries on. Unfinished ones are retried by the sweep.
  ctx.waitUntil(sendAll(env, serviceAccount, pushes))
  return Response.json({ taken: pushes.length })
}

async function sendAll(env, key, pushes) {
  let token
  try {
    token = await accessToken(key)
  } catch (e) {
    console.error('fcm token', String(e))
    return
  }
  await Promise.allSettled(pushes.map(async (item) => {
    try {
      const gone = []
      let retry = false
      await Promise.allSettled((item.fids || []).map(async (fid) => {
        const response = await fetch(`https://fcm.googleapis.com/v1/projects/${key.project_id}/messages:send`, {
          method: 'POST',
          headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
          body: JSON.stringify({ message: buildMessage(item, fid) }),
          signal: AbortSignal.timeout(15_000),
        }).catch(() => null)
        if (response?.ok) {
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
          console.error('fcm', item.kind, status)
          return
        }
        if (status === 401) {
          cachedToken = null
          retry = true
        } else if (response === null || status === 429 || (status !== undefined && status >= 500)) {
          retry = true
        }
        console.error('fcm', item.kind, status ?? 'network')
        await response?.body?.cancel().catch(() => {})
      }))
      if (retry) return
      const proof = await hmac(env.WORKER_KEY, `${item.id}:${gone.join(',')}`)
      const finished = await rpc(env, 'worker_finish_push', { push_id: item.id, gone_fids: gone, proof }, null)
      if (!finished.ok) console.error('finish_push', finished.status)
    } catch (e) {
      console.error('sendAll item failed', item?.id, String(e))
    }
  }))
}

/** Data-only, so the app itself groups, updates and withdraws notifications. FCM data values are strings. */
export function buildMessage(item, fid) {
  const data = { v: '1', kind: item.kind, account: item.recipient_id }
  for (const [name, value] of Object.entries(item.payload || {})) if (value !== null && value !== undefined) data[name] = String(value)
  return {
    fid,
    data,
    android: item.kind === 'message' || item.kind === 'friend' || item.kind === 'alert'
      ? { priority: 'HIGH', ttl: '86400s' }
      // Shown on the phone, and still worth showing a few days later.
      : item.kind === 'update'
      ? { priority: 'HIGH', ttl: '259200s' }
      // Ringing late is worse than not ringing, and stopping must be as quick as starting.
      : item.kind === 'call' || item.kind === 'call_over'
      ? { priority: 'HIGH', ttl: item.kind === 'call' ? '45s' : '86400s' }
      // These show nothing new, and silent high-priority messages get an app deprioritised.
      : { priority: 'NORMAL', ttl: '3600s' },
  }
}

let cachedToken = null

async function accessToken(key) {
  if (cachedToken && cachedToken.until > Date.now()) return cachedToken.token
  const response = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: await signedAssertion(key) }),
  })
  if (!response.ok) {
    await response.body?.cancel().catch(() => {})
    throw new Error(`token ${response.status}`)
  }
  const { access_token, expires_in } = await response.json()
  cachedToken = { token: access_token, until: Date.now() + (expires_in - 300) * 1000 }
  return access_token
}

async function signedAssertion(key, now = Math.floor(Date.now() / 1000)) {
  const pem = key.private_key.replace(/-----(BEGIN|END) PRIVATE KEY-----/g, '').replace(/\s/g, '')
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0))
  const algorithm = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }
  const signer = await crypto.subtle.importKey('pkcs8', der, algorithm, false, ['sign'])
  const part = (value) => base64url(encoder.encode(JSON.stringify(value)))
  const body = part({ alg: 'RS256', typ: 'JWT' }) + '.' + part({
    iss: key.client_email,
    scope: 'https://www.googleapis.com/auth/firebase.messaging',
    aud: 'https://oauth2.googleapis.com/token',
    iat: now,
    exp: now + 3600,
  })
  const signature = await crypto.subtle.sign(algorithm, signer, encoder.encode(body))
  return body + '.' + base64url(new Uint8Array(signature))
}

// Helpers -----------------------------------------------------------------------------------------------------------

/** A database function, as the signed-in user (auth) or with the publishable key only (null). */
async function rpc(env, name, args, auth) {
  const headers = { apikey: env.SUPABASE_KEY, 'content-type': 'application/json' }
  if (auth) headers.authorization = auth
  const response = await fetch(`${env.SUPABASE_URL}/rest/v1/rpc/${name}`, { method: 'POST', headers, body: JSON.stringify(args) })
  const text = await response.text()
  let body = null
  try {
    body = text ? JSON.parse(text) : null
  } catch {
    body = text
  }
  return { ok: response.ok, status: response.status, body }
}

const said = (answer, word) => typeof answer.body?.message === 'string' && answer.body.message.includes(word)

/** The database's own words for what went wrong, the same answers the media-link function gave. */
export function refusal(answer) {
  if (answer.status === 401) return fail(401, 'not_signed_in')
  if (said(answer, 'already_done')) return fail(400, 'invalid_media')
  for (const code of ['invalid_media', 'too_large']) if (said(answer, code)) return fail(400, code)
  if (said(answer, 'gone')) return fail(410, 'gone')
  if (said(answer, 'not_found')) return fail(403, 'not_allowed')
  console.error('refused', answer.status, JSON.stringify(answer.body))
  return fail(500, 'check_failed')
}

export async function hmac(key, text) {
  const k = await crypto.subtle.importKey('raw', encoder.encode(key), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])
  const signature = new Uint8Array(await crypto.subtle.sign('HMAC', k, encoder.encode(text)))
  return [...signature].map((b) => b.toString(16).padStart(2, '0')).join('')
}

/** Compares without revealing how much matched. */
async function same(a, b) {
  const [x, y] = await Promise.all([a, b].map(async (s) => new Uint8Array(await crypto.subtle.digest('SHA-256', encoder.encode(s)))))
  let difference = 0
  for (let i = 0; i < x.length; i++) difference |= x[i] ^ y[i]
  return difference === 0
}

function base64url(bytes) {
  let text = ''
  for (const b of bytes) text += String.fromCharCode(b)
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}
