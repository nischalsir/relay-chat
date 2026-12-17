import { withSupabase } from 'npm:@supabase/server@1'
import { usable } from './ice.ts'

// Short-lived relay access for someone who is in a call right now. Without the relay key, only STUN is returned:
// most calls still connect, but some mobile networks need the relay.
const STUN = [{ urls: ['stun:stun.cloudflare.com:3478'] }]
const LIFETIME_SECONDS = 3600

const fail = (status: number, error: string) => Response.json({ error }, { status })

export default {
  fetch: withSupabase({ auth: 'user' }, async (req, ctx) => {
    if (req.method !== 'POST') return fail(405, 'method_not_allowed')
    if (!ctx.userClaims?.id) return fail(401, 'not_signed_in')
    const { data, error } = await ctx.supabase.rpc('has_live_call')
    if (error) return fail(500, 'call_check_failed')
    if (data !== true) return fail(403, 'not_allowed')

    const { error: rateError } = await ctx.supabase.rpc('check_turn_rate')
    if (rateError) {
      if (rateError.message?.includes('rate_limited')) return fail(429, 'rate_limited')
      return fail(500, 'rate_check_failed')
    }

    const id = Deno.env.get('TURN_KEY_ID')
    const token = Deno.env.get('TURN_KEY_API_TOKEN')
    if (!id || !token) return Response.json({ relay: false, iceServers: STUN })

    const response = await fetch(`https://rtc.live.cloudflare.com/v1/turn/keys/${id}/credentials/generate-ice-servers`, {
      method: 'POST',
      headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' },
      body: JSON.stringify({ ttl: LIFETIME_SECONDS }),
      signal: AbortSignal.timeout(10_000),
    }).catch(() => null)
    if (!response?.ok) {
      console.error('turn', response?.status ?? 'network')
      await response?.body?.cancel().catch(() => {})
      return Response.json({ relay: false, iceServers: STUN })
    }
    const payload = await response.json().catch(() => null) as { iceServers?: unknown } | null
    const servers = payload?.iceServers ? usable(payload.iceServers as Parameters<typeof usable>[0]) : []
    if (servers.length === 0) return Response.json({ relay: false, iceServers: STUN })
    return Response.json({ relay: true, iceServers: servers })
  }),
}
