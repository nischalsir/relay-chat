type Server = { urls: string | string[]; username?: string; credential?: string }

/** Port 53 is blocked on many networks and only slows connecting down. */
export function usable(servers: Server | Server[] | null | undefined) {
  if (!servers) return []
  return (Array.isArray(servers) ? servers : [servers])
    .filter((s): s is Server => !!s && typeof s === 'object' && s.urls !== undefined && s.urls !== null)
    .map((s) => ({
      ...s,
      urls: (Array.isArray(s.urls) ? s.urls : [s.urls]).filter((u) => typeof u === 'string' && !/:53(\?|$)/.test(u)),
    }))
    .filter((s) => s.urls.length > 0)
}
