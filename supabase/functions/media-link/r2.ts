import type { AwsClient } from 'npm:aws4fetch@1'

// conversation/sender/message/file, the same shape as private.media_conversation accepts.
const UUID = '[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}'
const PATH = new RegExp(`^${UUID}/${UUID}/${UUID}/[A-Za-z0-9._-]{1,80}$`)

export function validPath(path: unknown): path is string {
  if (typeof path !== 'string' || !PATH.test(path)) return false
  const file = path.slice(path.lastIndexOf('/') + 1)
  return file !== '.' && file !== '..'
}

export function objectUrl(account: string, bucket: string, path: string): string {
  return `https://${account}.r2.cloudflarestorage.com/${bucket}/${path.split('/').map(encodeURIComponent).join('/')}`
}

/**
 * What an upload must send, signed into its link: exactly the agreed size (R2 refuses any other with 403), and
 * If-None-Match: * so a finished file can never be replaced (R2 answers 412).
 */
export function uploadHeaders(size: number): Record<string, string> {
  return { 'content-length': String(size), 'if-none-match': '*' }
}

/** A link anyone holding it may use, for this one object and method, until it expires. */
export async function signedUrl(
  client: AwsClient,
  url: string,
  method: 'GET' | 'PUT',
  seconds: number,
  headers: Record<string, string> = {},
): Promise<string> {
  const target = new URL(url)
  target.searchParams.set('X-Amz-Expires', String(seconds))
  const signed = await client.sign(target.toString(), { method, headers, aws: { signQuery: true, allHeaders: true } })
  return signed.url
}
