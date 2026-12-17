import { createClient } from 'npm:@supabase/supabase-js@2'
import QRCode from 'npm:qrcode@1'
import { cardLink, cleanName, corsHeaders, qrRows, shownDesign } from './card.ts'

// The public profile card behind relay-chat-1fg.pages.dev/u/<username>. No sign-in: it answers only
// for people who turned their public card on, and only with what the card shows. The photo is a
// short-lived signed link; the avatars bucket itself stays private.
const PHOTO_SECONDS = 600

const reply = (status: number, body: unknown, cache = 'no-store') =>
  Response.json(body, { status, headers: { ...corsHeaders, 'cache-control': cache } })

export default {
  async fetch(req: Request): Promise<Response> {
    if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: corsHeaders })
    if (req.method !== 'GET') return reply(405, { error: 'method_not_allowed' })
    const url = new URL(req.url)
    const name = cleanName(url.searchParams.get('u'))
    if (!name) return reply(400, { error: 'invalid_username' })
    const rawRef = cleanName(url.searchParams.get('ref'))
    const ref = rawRef && rawRef === name ? rawRef : null

    const admin = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
      auth: { persistSession: false },
    })
    const { data, error } = await admin.rpc('profile_card', { name })
    if (error) {
      console.error('profile-card', error.message)
      return reply(500, { error: 'check_failed' })
    }
    const card = Array.isArray(data) ? data[0] : null
    // Private, missing and renamed look the same, so the page cannot be used to probe accounts.
    if (!card?.username) return reply(404, { error: 'not_found' }, 'public, max-age=60')

    let photo: string | null = null
    if (card.avatar_path) {
      const signed = await admin.storage.from('avatars').createSignedUrl(card.avatar_path, PHOTO_SECONDS)
      if (signed.error) console.error('profile-card: createSignedUrl failed', signed.error)
      photo = signed.data?.signedUrl ?? null
    }
    const link = cardLink(card.username, ref)
    const qr = QRCode.create(link, { errorCorrectionLevel: 'M' })
    return reply(200, {
      username: card.username,
      displayName: card.display_name || card.username,
      verified: card.verified === true,
      design: shownDesign(card.design),
      photo,
      link,
      qr: { size: qr.modules.size, rows: qrRows(qr.modules) },
    }, 'public, max-age=60')
  },
}
