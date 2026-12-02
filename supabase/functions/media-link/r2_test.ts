import { AwsClient } from 'npm:aws4fetch@1'
import { objectUrl, signedUrl, uploadHeaders, validPath } from './r2.ts'

const conversation = '11111111-1111-1111-1111-111111111111'
const sender = '22222222-2222-2222-2222-222222222222'
const message = '33333333-3333-3333-3333-333333333333'
const path = `${conversation}/${sender}/${message}/thumb.jpg`

const check = (ok: boolean, what: unknown) => {
  if (!ok) throw new Error(String(what))
}

Deno.test('an object lives in the account bucket under its own path', () => {
  const got = objectUrl('acct', 'bucket', path)
  check(got === `https://acct.r2.cloudflarestorage.com/bucket/${path}`, got)
})

Deno.test('each part of the path is encoded', () => {
  const got = objectUrl('acct', 'bucket', 'a b/c#d')
  check(got === 'https://acct.r2.cloudflarestorage.com/bucket/a%20b/c%23d', got)
})

Deno.test('a signed upload link lasts five minutes and is signed for R2', async () => {
  const client = new AwsClient({ accessKeyId: 'KEY', secretAccessKey: 'SECRET', service: 's3', region: 'auto' })
  const url = new URL(await signedUrl(client, objectUrl('acct', 'bucket', path), 'PUT', 300))
  check(url.searchParams.get('X-Amz-Expires') === '300', url)
  check((url.searchParams.get('X-Amz-Signature') ?? '').length === 64, url)
  check((url.searchParams.get('X-Amz-Credential') ?? '').endsWith('/auto/s3/aws4_request'), url)
  check(url.pathname === `/bucket/${path}`, url)
})

Deno.test('an upload link is only good for a file of the agreed size, and only once', async () => {
  const client = new AwsClient({ accessKeyId: 'KEY', secretAccessKey: 'SECRET', service: 's3', region: 'auto' })
  const url = new URL(await signedUrl(client, objectUrl('acct', 'bucket', path), 'PUT', 300, uploadHeaders(1234)))
  check(url.searchParams.get('X-Amz-SignedHeaders') === 'content-length;host;if-none-match', url)
})

Deno.test('upload headers name the size and refuse to replace', () => {
  const got = uploadHeaders(1234)
  check(got['content-length'] === '1234' && got['if-none-match'] === '*', JSON.stringify(got))
})

Deno.test('a download link differs from an upload link', async () => {
  const client = new AwsClient({ accessKeyId: 'KEY', secretAccessKey: 'SECRET', service: 's3', region: 'auto' })
  const put = await signedUrl(client, objectUrl('acct', 'bucket', path), 'PUT', 300)
  const get = await signedUrl(client, objectUrl('acct', 'bucket', path), 'GET', 300)
  check(put !== get, 'same signature')
})

Deno.test('only real chat file paths are accepted', () => {
  check(validPath(path), path)
  check(validPath(`${conversation}/${sender}/${message}/f1`), 'neutral name')
  check(!validPath(`${conversation}/${sender}/${message}/../x`), '..')
  check(!validPath(`${conversation}/${sender}/x`), 'missing part')
  check(!validPath(`${conversation}/${sender}/${message}/${'a'.repeat(81)}`), 'long name')
  check(!validPath(42), 'number')
  check(!validPath(undefined), 'nothing')
})
