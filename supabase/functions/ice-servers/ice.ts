type Server = { urls: string | string[]; username?: string; credential?: string }

/** Port 53 is blocked on many networks and only slows connecting down. */
export function usable(servers: Server | Server[]) {
  return (Array.isArray(servers) ? servers : [servers])
    .map((s) => ({ ...s, urls: (Array.isArray(s.urls) ? s.urls : [s.urls]).filter((u) => !/:53(\?|$)/.test(u)) }))
    .filter((s) => s.urls.length > 0)
}
