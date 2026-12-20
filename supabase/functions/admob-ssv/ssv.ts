const KEYS_URL = 'https://www.gstatic.com/admob/reward/verifier-keys.json'
const KEY_CACHE_MS = 6 * 60 * 60 * 1000

const GOOGLE_TEST_PUBLISHER = '3940256099942544'
const GOOGLE_TEST_UNIT_IDS = new Set([
  '5224354917', // Test Rewarded
  '1712485313', // Test Rewarded (iOS)
  '5354046379', // Test Rewarded Interstitial
  '6978759866', // Test Rewarded Interstitial (iOS)
  '2247696110', // Test Native Advanced
  '1044960115', // Test Native Video
  '6300978111', // Test Banner
  '1033173712', // Test Interstitial
])

type VerifierKeyEntry = {
  keyId: number
  pem: string
  base64: string
}

let cachedKeys: Map<string, CryptoKey> | null = null
let cachedAt = 0

export function base64ToBytes(b64: string): Uint8Array<ArrayBuffer> {
  const normalized = b64.replace(/-/g, '+').replace(/_/g, '/')
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4)
  const binary = atob(padded)
  const out = new Uint8Array(new ArrayBuffer(binary.length))
  for (let i = 0; i < binary.length; i++) out[i] = binary.charCodeAt(i)
  return out
}

/**
 * Google AdMob SSV signs the raw query payload with ECDSA SHA-256 and encodes the signature in ASN.1 DER.
 * Web Crypto's SubtleCrypto.verify('ECDSA') expects IEEE P1363 (r || s, 64 bytes for P-256).
 */
export function derToP1363(der: Uint8Array, size = 32): Uint8Array<ArrayBuffer> | null {
  if (der.length === size * 2) {
    const copy = new Uint8Array(new ArrayBuffer(size * 2))
    copy.set(der)
    return copy
  }
  if (der.length < 8 || der[0] !== 0x30) return null
  let offset = 2
  if ((der[1] & 0x80) !== 0) {
    const lenBytes = der[1] & 0x7f
    if (lenBytes > 2 || offset + lenBytes > der.length) return null
    offset += lenBytes
  }
  if (der[offset] !== 0x02) return null
  const rLen = der[offset + 1]
  const rStart = offset + 2
  const rEnd = rStart + rLen
  if (rEnd >= der.length || der[rEnd] !== 0x02) return null
  const sLen = der[rEnd + 1]
  const sStart = rEnd + 2
  const sEnd = sStart + sLen
  if (sEnd > der.length) return null

  const r = der.slice(rStart, rEnd)
  const s = der.slice(sStart, sEnd)
  const out = new Uint8Array(new ArrayBuffer(size * 2))

  const copyPadded = (src: Uint8Array, destOffset: number): boolean => {
    let i = 0
    while (i < src.length - 1 && src[i] === 0) i++
    const trimmed = src.slice(i)
    if (trimmed.length > size) return false
    out.set(trimmed, destOffset + (size - trimmed.length))
    return true
  }
  if (!copyPadded(r, 0) || !copyPadded(s, size)) return null
  return out
}

export async function loadVerifierKeys(force = false): Promise<Map<string, CryptoKey>> {
  if (!force && cachedKeys && Date.now() - cachedAt < KEY_CACHE_MS) {
    return cachedKeys
  }
  const res = await fetch(KEYS_URL)
  if (!res.ok) throw new Error(`verifier_keys_http_${res.status}`)
  const json = (await res.json()) as { keys?: VerifierKeyEntry[] }
  const map = new Map<string, CryptoKey>()
  for (const k of json.keys ?? []) {
    if (!k?.keyId || !k?.base64) continue
    const key = await crypto.subtle.importKey(
      'spki',
      base64ToBytes(k.base64),
      { name: 'ECDSA', namedCurve: 'P-256' },
      false,
      ['verify'],
    )
    map.set(String(k.keyId), key)
  }
  cachedKeys = map
  cachedAt = Date.now()
  return map
}

/** The signed part of a callback as Google signs it: everything before the signature, decoded ("Verified ad", not "Verified%20ad"). */
function signedText(rawQuery: string): string | null {
  const end = rawQuery.indexOf('&signature=')
  if (end <= 0) return null
  try {
    return decodeURIComponent(rawQuery.slice(0, end))
  } catch {
    return null
  }
}

export async function verifyAdMobPayload(
  rawQuery: string,
  signatureB64: string,
  keyId: string,
  getKeys: (force: boolean) => Promise<Map<string, CryptoKey>> = loadVerifierKeys,
): Promise<boolean> {
  const payload = signedText(rawQuery)
  if (payload === null) return false
  let rawSig: Uint8Array
  try {
    rawSig = base64ToBytes(signatureB64)
  } catch {
    return false
  }
  const p1363Sig = derToP1363(rawSig, 32)
  if (!p1363Sig) return false

  let keys = await getKeys(false)
  let key = keys.get(keyId)
  if (!key) {
    keys = await getKeys(true)
    key = keys.get(keyId)
  }
  if (!key) return false

  return await crypto.subtle.verify(
    { name: 'ECDSA', hash: 'SHA-256' },
    key,
    p1363Sig,
    new TextEncoder().encode(payload),
  )
}

export function isGoogleTestAdUnit(adUnit: string | null | undefined): boolean {
  const clean = (adUnit ?? '').trim()
  if (!clean) return false
  if (clean.includes(GOOGLE_TEST_PUBLISHER)) return true
  const suffix = clean.includes('/') ? clean.slice(clean.lastIndexOf('/') + 1) : clean
  return GOOGLE_TEST_UNIT_IDS.has(suffix)
}

export type RewardKind = 'verified' | 'ai'

export function parseRewardKind(customData: string | null | undefined): RewardKind | null {
  const clean = (customData ?? '').trim().toLowerCase()
  if (clean === 'verified') return 'verified'
  if (clean === 'ai') return 'ai'
  return null
}

export type SignedReward = {
  userId: string
  kind: RewardKind
  transactionId: string
  adUnit: string
  adNetwork: string | null
  customData: string
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const unitNumber = (unit: string) => unit.trim().slice(unit.trim().lastIndexOf('/') + 1)

/**
 * The reward in a callback whose signature already checked out, or why it doesn't count.
 * Google signs for every AdMob account with the same keys, so a good signature alone proves nothing about whose ad it was:
 * the ad unit must be one of ours ([ourUnits]: "ca-app-pub-…/111, 222"). Only the part before the signature is signed,
 * so only that part is read, and in its signed, decoded form: where a value was escaped isn't signed, so a name that
 * comes twice may be smuggled in and the whole callback is refused.
 */
export function signedReward(rawQuery: string, ourUnits: string, allowTestAds = false): SignedReward | { ignored: string } {
  const pairs = (signedText(rawQuery) ?? '').split('&').map((pair) => {
    const eq = pair.indexOf('=')
    return eq < 0 ? [pair, ''] as const : [pair.slice(0, eq), pair.slice(eq + 1)] as const
  })
  const params = new Map(pairs)
  if (params.size !== pairs.length) return { ignored: 'repeated_params' }
  const adUnit = unitNumber(params.get('ad_unit') ?? '')
  if (isGoogleTestAdUnit(adUnit)) {
    if (!allowTestAds) return { ignored: 'test_ad_unit' }
  } else if (!adUnit || !ourUnits.split(',').map(unitNumber).includes(adUnit)) {
    return { ignored: 'not_our_ad_unit' }
  }
  const userId = params.get('user_id')?.trim() ?? ''
  const transactionId = params.get('transaction_id')?.trim() ?? ''
  const customData = params.get('custom_data')?.trim() ?? ''
  const kind = parseRewardKind(customData)
  if (!transactionId || !UUID_RE.test(userId) || !kind) return { ignored: 'missing_or_invalid_params' }
  return { userId, kind, transactionId, adUnit, adNetwork: params.get('ad_network')?.trim() || null, customData }
}
