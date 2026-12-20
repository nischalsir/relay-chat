import { createClient } from 'npm:@supabase/supabase-js@2'
import { signedReward, verifyAdMobPayload } from './ssv.ts'

/**
 * Google AdMob Server-Side Verification (SSV) callback handler.
 *
 * Configure this URL in AdMob console for your Rewarded Ad units:
 *   https://<project-ref>.supabase.co/functions/v1/admob-ssv
 *
 * The secret ADMOB_REWARDED_UNITS must list our rewarded ad units, separated by commas; nothing is rewarded without it.
 *
 * Deploy with JWT verification OFF (`supabase functions deploy admob-ssv --no-verify-jwt`)
 * because Google's AdMob servers invoke this endpoint directly with an ECDSA signature.
 */

Deno.serve(async (req) => {
  if (req.method !== 'GET') {
    return new Response('method_not_allowed', { status: 405 })
  }

  const url = new URL(req.url)
  const rawQuery = url.search.startsWith('?') ? url.search.slice(1) : url.search
  const signature = url.searchParams.get('signature')?.trim() ?? ''
  const keyId = url.searchParams.get('key_id')?.trim() ?? ''
  if (!signature || !keyId) {
    return Response.json({ ok: false, error: 'missing_signature' }, { status: 400 })
  }

  let valid = false
  try {
    valid = await verifyAdMobPayload(rawQuery, signature, keyId)
  } catch (err) {
    console.error('admob-ssv: key fetch or verify error', err)
    return Response.json({ ok: false, error: 'verify_error' }, { status: 500 })
  }
  if (!valid) {
    console.warn('admob-ssv: invalid signature', { keyId })
    return Response.json({ ok: false, error: 'invalid_signature' }, { status: 403 })
  }

  const allowTestAds = (Deno.env.get('ADMOB_ALLOW_TEST_ADS') ?? '').toLowerCase() === 'true'
  const reward = signedReward(rawQuery, Deno.env.get('ADMOB_REWARDED_UNITS') ?? '', allowTestAds)
  if ('ignored' in reward) {
    // Really from Google, so answer 200: AdMob's own "Verify URL" check needs it, and it stops retries.
    console.warn('admob-ssv: ignored', reward.ignored)
    return Response.json({ ok: false, ignored: reward.ignored })
  }

  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })

  const { data, error } = await db.rpc('record_verified_ad_reward', {
    p_user_id: reward.userId,
    p_tx_id: reward.transactionId,
    p_kind: reward.kind,
    p_ad_unit: reward.adUnit,
    p_ad_network: reward.adNetwork,
    p_custom_data: reward.customData,
    p_verified_ssv: true,
  })
  if (error) {
    console.error('admob-ssv: record_verified_ad_reward failed', error)
    return Response.json({ ok: false, error: 'db_error' }, { status: 500 })
  }

  return Response.json(data ?? { ok: true }, { status: 200 })
})
