import { assertEquals } from 'jsr:@std/assert@1'
import {
  base64ToBytes,
  derToP1363,
  isGoogleTestAdUnit,
  parseRewardKind,
  signedReward,
  verifyAdMobPayload,
} from './ssv.ts'

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = ''
  for (const b of bytes) binary += String.fromCharCode(b)
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

/** Wraps raw 64-byte IEEE P1363 (r || s) into ASN.1 DER, matching what Google AdMob SSV sends. */
function p1363ToDer(sig: Uint8Array): Uint8Array {
  const encodeInt = (part: Uint8Array): number[] => {
    let i = 0
    while (i < part.length - 1 && part[i] === 0) i++
    const trimmed = Array.from(part.slice(i))
    if ((trimmed[0] & 0x80) !== 0) trimmed.unshift(0)
    return [0x02, trimmed.length, ...trimmed]
  }
  const r = encodeInt(sig.slice(0, 32))
  const s = encodeInt(sig.slice(32, 64))
  return new Uint8Array([0x30, r.length + s.length, ...r, ...s])
}

async function makeTestKeyPair() {
  const pair = await crypto.subtle.generateKey(
    { name: 'ECDSA', namedCurve: 'P-256' },
    true,
    ['sign', 'verify'],
  )
  const spki = new Uint8Array(await crypto.subtle.exportKey('spki', pair.publicKey))
  const pubKey = await crypto.subtle.importKey(
    'spki',
    spki,
    { name: 'ECDSA', namedCurve: 'P-256' },
    false,
    ['verify'],
  )
  return { privateKey: pair.privateKey, publicKey: pubKey }
}

Deno.test('SSV accepts valid DER-encoded ECDSA P-256 signature and rejects tampered payloads', async () => {
  const { privateKey, publicKey } = await makeTestKeyPair()
  const payload =
    'ad_network=5450213213286189855&ad_unit=1234567890&custom_data=verified&reward_amount=1&reward_item=verified&timestamp=1700000000000&transaction_id=tx-abc-1&user_id=00000000-0000-0000-0000-0000000000a1'

  const rawSig = new Uint8Array(
    await crypto.subtle.sign({ name: 'ECDSA', hash: 'SHA-256' }, privateKey, new TextEncoder().encode(payload)),
  )
  const derSig = p1363ToDer(rawSig)
  const sigB64 = bytesToBase64Url(derSig)
  const fullQuery = `${payload}&signature=${sigB64}&key_id=999`

  const keys = new Map<string, CryptoKey>([['999', publicKey]])

  assertEquals(await verifyAdMobPayload(fullQuery, sigB64, '999', async () => keys), true)

  // Tampered user_id must fail
  const tampered = fullQuery.replace('0000000000a1', '0000000000a2')
  assertEquals(await verifyAdMobPayload(tampered, sigB64, '999', async () => keys), false)

  // Wrong key_id must fail
  assertEquals(await verifyAdMobPayload(fullQuery, sigB64, '111', async () => keys), false)

  // Missing &signature= delimiter must fail
  assertEquals(await verifyAdMobPayload(payload, sigB64, '999', async () => keys), false)
})

Deno.test('derToP1363 rejects malformed ASN.1 bytes', () => {
  assertEquals(derToP1363(new Uint8Array([0x01, 0x02, 0x03])), null)
  assertEquals(derToP1363(new Uint8Array(64))?.length, 64)
})

Deno.test('Google test ad units are detected and blocked in production', () => {
  assertEquals(isGoogleTestAdUnit('5224354917'), true)
  assertEquals(isGoogleTestAdUnit('ca-app-pub-3940256099942544/5224354917'), true)
  assertEquals(isGoogleTestAdUnit('1712485313'), true)
  assertEquals(isGoogleTestAdUnit('5354046379'), true)
  assertEquals(isGoogleTestAdUnit('2247696110'), true)
  assertEquals(isGoogleTestAdUnit('ca-app-pub-1234567890123456/9876543210'), false)
  assertEquals(isGoogleTestAdUnit('9876543210'), false)
})

Deno.test('parseRewardKind allows only verified and ai (rejects stars and unknown)', () => {
  assertEquals(parseRewardKind('verified'), 'verified')
  assertEquals(parseRewardKind('VERIFIED'), 'verified')
  assertEquals(parseRewardKind('ai'), 'ai')
  assertEquals(parseRewardKind('AI'), 'ai')
  assertEquals(parseRewardKind('stars'), null)
  assertEquals(parseRewardKind(''), null)
  assertEquals(parseRewardKind('other'), null)
})

const me = '00000000-0000-0000-0000-0000000000a1'
const signed = (unit: string, rest = `&custom_data=verified&transaction_id=tx1&user_id=${me}`) =>
  `ad_network=54&ad_unit=${unit}${rest}&signature=abc&key_id=9`

Deno.test('a reward counts only for our own ad units', () => {
  const ours = 'ca-app-pub-1/111, 222'
  assertEquals(signedReward(signed('111'), ours), { userId: me, kind: 'verified', transactionId: 'tx1', adUnit: '111', adNetwork: '54', customData: 'verified' })
  assertEquals('adUnit' in signedReward(signed('222'), ours), true)
  // Google signs for every AdMob account with the same keys, so somebody else's ad unit passes the signature check.
  assertEquals(signedReward(signed('333'), ours), { ignored: 'not_our_ad_unit' })
  assertEquals(signedReward(signed('111'), ''), { ignored: 'not_our_ad_unit' })
  assertEquals(signedReward(signed('5224354917'), '5224354917'), { ignored: 'test_ad_unit' })
})

Deno.test('only the part Google signed is believed', () => {
  const noUser = signed('111', '&custom_data=verified&transaction_id=tx1') + `&user_id=${me}`
  assertEquals(signedReward(noUser, '111'), { ignored: 'missing_or_invalid_params' })
  assertEquals(signedReward(signed('111', `&custom_data=stars&transaction_id=t&user_id=${me}`), '111'), { ignored: 'missing_or_invalid_params' })
})

// What AdMob's "Verify URL" really sent on 2026-12-20, with Google's public key of that day.
const GOOGLE_KEY = 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE+nzvoGqvDeB9+SzE6igTl7TyK4JBbglwir9oTcQta8NuG26ZpZFxt+F2NDk7asTE6/2Yc8i1ATcGIqtuS5hv0Q=='
const GOOGLE_SIGNATURE = 'MEYCIQCGrZvmfCD1xA8ZBCZHF6UN7zSUYFOENzzZ0W8xK3HILgIhALtBrgWMh0LpGjPFH438aZaAYkQaMxMKRvfEDWke5j6u'
const GOOGLE_QUERY =
  `ad_network=5450213213286189855&ad_unit=1234567890&reward_amount=1&reward_item=Verified%20ad&timestamp=1797779968861&transaction_id=123456789&signature=${GOOGLE_SIGNATURE}&key_id=3335741209`

Deno.test('a real callback from Google with a space in it checks out', async () => {
  const key = await crypto.subtle.importKey('spki', base64ToBytes(GOOGLE_KEY), { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify'])
  const keys = async () => new Map([['3335741209', key]])
  assertEquals(await verifyAdMobPayload(GOOGLE_QUERY, GOOGLE_SIGNATURE, '3335741209', keys), true)
  assertEquals(await verifyAdMobPayload(GOOGLE_QUERY.replace('Verified%20ad', 'Verified%20ae'), GOOGLE_SIGNATURE, '3335741209', keys), false)
  assertEquals(await verifyAdMobPayload('a=%zz&signature=x', GOOGLE_SIGNATURE, '3335741209', keys), false)
})

Deno.test('nobody can hide a second ad unit or person inside a value', () => {
  const user = '00000000-0000-0000-0000-0000000000a1'
  // The signature covers the decoded text, so moving the escapes around keeps it valid: both spellings must be refused.
  const decoded = `ad_network=1&ad_unit=666&custom_data=x&ad_unit=111&custom_data=verified&transaction_id=t&user_id=${user}`
  const moved = decoded.replace('&ad_unit=666&custom_data=x', '%26ad_unit%3D666%26custom_data%3Dx')
  assertEquals(signedReward(decoded + '&signature=s', '111'), { ignored: 'repeated_params' })
  assertEquals(signedReward(moved + '&signature=s', '111'), { ignored: 'repeated_params' })
})
