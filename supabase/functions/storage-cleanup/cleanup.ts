export type Queued = { path: string; store: string }

/** Files to remove, by where they are kept. Anything else is left alone. */
export function split(rows: Queued[]): { r2: string[]; supabase: string[] } {
  return {
    r2: rows.filter((r) => r.store === 'r2').map((r) => r.path),
    supabase: rows.filter((r) => r.store === 'supabase').map((r) => r.path),
  }
}

const UUID = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'
const ID_PHOTO = new RegExp(`^${UUID}/${UUID}\\.webp$`)

/** ID photos to remove from relay-ids: only paths shaped <user id>/<uuid>.webp. */
export function idPaths(rows: { path: string }[]): string[] {
  return rows.map((r) => r.path).filter((p) => typeof p === 'string' && ID_PHOTO.test(p))
}

const CHANNEL_FILE = new RegExp(`^channels/${UUID}/${UUID}\\.webp$`)

/** Channel photos and covers to remove, by bucket: only paths shaped channels/<channel id>/<uuid>.webp. */
export function channelFiles(rows: { bucket: string; path: string }[]): { avatars: string[]; covers: string[] } {
  const of = (bucket: string) =>
    rows.filter((r) => r.bucket === bucket && typeof r.path === 'string' && CHANNEL_FILE.test(r.path)).map((r) => r.path)
  return { avatars: of('avatars'), covers: of('covers') }
}
