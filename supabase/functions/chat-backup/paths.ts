const UUID = '[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}'
const BACKUP = new RegExp(`^backups/(${UUID})/${UUID}$`)

/** A backup file of this person's, as private.backup_upload names them. */
export function ownBackup(path: unknown, uid: string): path is string {
  if (typeof path !== 'string') return false
  return BACKUP.exec(path)?.[1] === uid
}
