import type { AwsClient } from 'npm:aws4fetch@1'

// conversation/sender/message/file, the same shape as private.media_conversation accepts.
const UUID = '[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}'
const PATH = new RegExp(`^${UUID}/${UUID}/${UUID}/[A-Za-z0-9._-]{1,80}$`)

export function validPath(path: unknown): path is string {
  return typeof path === 'string' && PATH.test(path)
}

export function objectUrl(account: string, bucket: string, path: string): string {
  return `https://${account}.r2.cloudflarestorage.com/${bucket}/${path.split('/').map(encodeURIComponent).join('/')}`
}

/** A link anyone holding it may use, for this one object and method, until it expires. */
export async function signedUrl(client: AwsClient, url: string, method: 'GET' | 'PUT', seconds: number): Promise<string> {
  const target = new URL(url)
  target.searchParams.set('X-Amz-Expires', String(seconds))
  const signed = await client.sign(target.toString(), { method, aws: { signQuery: true } })
  return signed.url
}
