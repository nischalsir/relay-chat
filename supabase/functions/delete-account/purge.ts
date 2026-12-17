// Erasing an account for good: today's deletion, run by the daily job once an account's 15 days are up.

export const USER_BUCKETS = ['avatars', 'covers', 'highlights', 'relay-receipts']

type Storage = { storage: { from: (bucket: string) => { list: (p: string, o?: { limit?: number; offset?: number }) => Promise<{ data: Array<{ name: string; id: string | null }> | null; error: unknown }>; remove: (paths: string[]) => Promise<{ error: unknown }> } } }
type Admin = Storage & { auth: { admin: { deleteUser: (id: string) => Promise<{ error: unknown }> } } }

/** Erases each account in turn; one that fails (or throws) stays due for the next run and never stops the rest. */
export async function purgeAll(
  ids: string[],
  eraseOne: (id: string) => Promise<boolean>,
): Promise<{ erased: string[]; failed: string[] }> {
  const erased: string[] = []
  const failed: string[] = []
  for (const id of ids) {
    let ok = false
    try {
      ok = await eraseOne(id)
    } catch (e) {
      console.error('purge: erase threw', { userId: id, error: String(e) })
    }
    ;(ok ? erased : failed).push(id)
  }
  return { erased, failed }
}

/** Deletes the auth user (the database rows go with it), then its files. False when the user could not be deleted. */
export async function eraseAccount(admin: Admin, id: string): Promise<boolean> {
  // The auth user goes first so a failure never leaves a live account with its files destroyed.
  const { error } = await admin.auth.admin.deleteUser(id)
  if (error) return false
  for (const bucket of USER_BUCKETS) {
    let ok = await purgeFolder(admin, bucket, id)
    if (!ok) ok = await purgeFolder(admin, bucket, id)
    if (!ok) console.error('purge: storage purge failed', { bucket, userId: id })
  }
  return true
}

async function purgeFolder(
  admin: Storage,
  bucket: string,
  prefix: string,
  depth = 0,
): Promise<boolean> {
  if (depth > 4) return false
  const seen = new Set<string>()
  let offset = 0
  for (let rounds = 0; rounds < 50; rounds++) {
    const { data, error } = await admin.storage.from(bucket).list(prefix, { limit: 100, offset })
    if (error) return false
    if (!data || data.length === 0) return true
    const files: string[] = []
    const folders: string[] = []
    for (const entry of data) {
      if (!entry.name || seen.has(entry.name)) continue
      seen.add(entry.name)
      const full = `${prefix}/${entry.name}`
      if (entry.id === null) folders.push(full)
      else files.push(full)
    }
    for (const sub of folders) {
      if (!(await purgeFolder(admin, bucket, sub, depth + 1))) return false
    }
    if (files.length > 0) {
      const { error: removeError } = await admin.storage.from(bucket).remove(files)
      if (removeError) return false
      // Removed files shift remaining items down; restart from offset 0 when files were deleted.
      offset = 0
    } else if (data.length < 100) {
      return true
    } else {
      offset += data.length
    }
  }
  return false
}
