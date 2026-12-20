import { createClient } from 'npm:@supabase/supabase-js@2'
import { isGoogleTestAdUnit, parseRewardKind, verifyAdMobPayload } from './ssv.ts'

/**
 * Google AdMob Server-Side Verification (SSV) callback handler.
 *
 * Configure this URL in AdMob console for your Rewarded Ad units:
 *   https://<project-ref>.supabase.co/functions/v1/admob-ssv
 *
 * Deploy with JWT verification OFF (`supabase functions deploy admob-ssv --no-verify-jwt`)
 * because Google's AdMob servers invoke this endpoint directly with an ECDSA signature.
 */

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

Deno.serve(async (req) => {
  if (req.method !== 'GET') {
    return new Response('method_not_allowed', { status: 405 })
  }

  const url = new URL(req.url)
  const rawQuery = url.search.startsWith('?') ? url.search.slice(1) : url.search
  const params = url.searchParams

  const signature = params.get('signature')?.trim() ?? ''
  const keyId = params.get('key_id')?.trim() ?? ''
  const transactionId = params.get('transaction_id')?.trim() ?? ''
  const userId = params.get('user_id')?.trim() ?? ''
  const customData = params.get('custom_data')?.trim() ?? ''
  const adUnit = params.get('ad_unit')?.trim() ?? null
  const adNetwork = params.get('ad_network')?.trim() ?? null

  const kind = parseRewardKind(customData)
  if (!signature || !keyId || !transactionId || !UUID_RE.test(userId) || !kind) {
    return Response.json({ ok: false, error: 'missing_or_invalid_params' }, { status: 400 })
  }

  // Never reward Google test ad units in production unless explicitly allowed in a dev environment.
  const allowTestAds = (Deno.env.get('ADMOB_ALLOW_TEST_ADS') ?? '').toLowerCase() === 'true'
  if (!allowTestAds && isGoogleTestAdUnit(adUnit)) {
    console.warn('admob-ssv: rejected test ad unit', { adUnit, transactionId })
    return Response.json({ ok: false, error: 'test_ad_unit_rejected' }, { status: 403 })
  }

  let valid = false
  try {
    valid = await verifyAdMobPayload(rawQuery, signature, keyId)
  } catch (err) {
    console.error('admob-ssv: key fetch or verify error', err)
    return Response.json({ ok: false, error: 'verify_error' }, { status: 500 })
  }
  if (!valid) {
    console.warn('admob-ssv: invalid signature', { keyId, transactionId })
    return Response.json({ ok: false, error: 'invalid_signature' }, { status: 403 })
  }

  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })

  const { data, error } = await db.rpc('record_verified_ad_reward', {
    p_user_id: userId,
    p_tx_id: transactionId,
    p_kind: kind,
    p_ad_unit: adUnit,
    p_ad_network: adNetwork,
    p_custom_data: customData || null,
    p_verified_ssv: true,
  })
  if (error) {
    console.error('admob-ssv: record_verified_ad_reward failed', error)
    return Response.json({ ok: false, error: 'db_error' }, { status: 500 })
  }

  return Response.json(data ?? { ok: true }, { status: 200 })
})
