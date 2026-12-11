// Pure helpers for the public profile card, kept apart from index.ts so they can be tested offline.

export const SITE = 'https://relay-chat-1fg.pages.dev'
export const DESIGNS = [
  'mint', 'bloom', 'pop', 'code', 'gold', 'silver',
  'ember', 'tide', 'grove', 'rainbow', 'goldholo', 'aurora', 'crystal', 'neon', 'opal',
] as const
export type Design = (typeof DESIGNS)[number]

/** A Relay username from the query, or null when it could not be one. */
export function cleanName(raw: string | null): string | null {
  const name = (raw ?? '').trim().replace(/^@/, '').toLowerCase()
  return /^[a-z0-9_]{3,20}$/.test(name) ? name : null
}

export const cardLink = (username: string, ref?: string | null) =>
  `${SITE}/u/${username}${ref && ref === username ? `?ref=${encodeURIComponent(ref)}` : ''}`

/** Unknown designs show as Mint, like the app does. */
export const shownDesign = (design: unknown): Design =>
  (DESIGNS as readonly unknown[]).includes(design) ? (design as Design) : 'mint'

/** The QR code as rows of "0"/"1", so the page can draw it without a QR library. */
export function qrRows(modules: { size: number; data: ArrayLike<number | boolean> }): string[] {
  const rows: string[] = []
  for (let y = 0; y < modules.size; y++) {
    let row = ''
    for (let x = 0; x < modules.size; x++) row += modules.data[y * modules.size + x] ? '1' : '0'
    rows.push(row)
  }
  return rows
}

export const corsHeaders = {
  'access-control-allow-origin': SITE,
  'access-control-allow-methods': 'GET, OPTIONS',
  'access-control-max-age': '86400',
  vary: 'origin',
}
