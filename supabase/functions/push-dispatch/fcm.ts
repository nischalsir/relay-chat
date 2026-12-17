export type Push = {
  id: number
  kind: 'message' | 'unsent' | 'read' | 'call' | 'call_over' | 'friend' | 'update' | 'alert'
  recipient_id: string
  payload: Record<string, string>
  fids: string[]
}

type ServiceAccount = { client_email: string; private_key: string; project_id: string }

const encoder = new TextEncoder()

function base64url(bytes: Uint8Array): string {
  let text = ''
  for (const b of bytes) text += String.fromCharCode(b)
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

/** Compares without revealing how much matched. */
export async function sameSecret(a: string, b: string): Promise<boolean> {
  const [x, y] = await Promise.all([a, b].map(async (s) =>
    new Uint8Array(await crypto.subtle.digest('SHA-256', encoder.encode(s)))))
  let difference = 0
  for (let i = 0; i < x.length; i++) difference |= x[i] ^ y[i]
  return difference === 0
}

/** Data-only, so the app itself groups, updates and withdraws notifications. FCM data values are strings. */
export function buildMessage(push: Push, fid: string) {
  const data: Record<string, string> = { v: '1', kind: push.kind, account: push.recipient_id }
  for (const [name, value] of Object.entries(push.payload)) if (value !== null) data[name] = String(value)
  return {
    fid,
    data,
    android: push.kind === 'message' || push.kind === 'friend' || push.kind === 'alert'
      ? { priority: 'HIGH', ttl: '86400s' }
      // Shown on the phone, and still worth showing a few days later.
      : push.kind === 'update'
      ? { priority: 'HIGH', ttl: '259200s' }
      // Ringing late is worse than not ringing, and stopping must be as quick as starting.
      : push.kind === 'call' || push.kind === 'call_over'
      ? { priority: 'HIGH', ttl: push.kind === 'call' ? '45s' : '86400s' }
      // These show nothing new, and silent high-priority messages get an app deprioritised.
      : { priority: 'NORMAL', ttl: '3600s' },
  }
}

export async function signedAssertion(key: ServiceAccount, now = Math.floor(Date.now() / 1000)): Promise<string> {
  const pem = key.private_key.replace(/-----(BEGIN|END) PRIVATE KEY-----/g, '').replace(/\s/g, '')
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0))
  const algorithm = { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }
  const signer = await crypto.subtle.importKey('pkcs8', der, algorithm, false, ['sign'])
  const part = (value: unknown) => base64url(encoder.encode(JSON.stringify(value)))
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

let cached: { token: string; until: number } | null = null

export function clearAccessTokenCache() {
  cached = null
}

export async function accessToken(key: ServiceAccount): Promise<string> {
  if (cached && cached.until > Date.now()) return cached.token
  const response = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: await signedAssertion(key),
    }),
    signal: AbortSignal.timeout(15_000),
  })
  if (!response.ok) {
    await response.body?.cancel().catch(() => {})
    throw new Error(`token ${response.status}`)
  }
  const { access_token, expires_in } = await response.json()
  cached = { token: access_token, until: Date.now() + (expires_in - 300) * 1000 }
  return access_token
}
