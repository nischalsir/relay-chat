export type Queued = { path: string; store: string }

/** Files to remove, by where they are kept. Anything else is left alone. */
export function split(rows: Queued[]): { r2: string[]; supabase: string[] } {
  return {
    r2: rows.filter((r) => r.store === 'r2').map((r) => r.path),
    supabase: rows.filter((r) => r.store === 'supabase').map((r) => r.path),
  }
}
