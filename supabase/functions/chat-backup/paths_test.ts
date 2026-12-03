import { assertEquals } from 'jsr:@std/assert@1'
import { ownBackup } from './paths.ts'

const me = '00000000-0000-0000-0000-0000000000d1'
const file = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'

Deno.test('only this person\'s backup files', () => {
  assertEquals(ownBackup(`backups/${me}/${file}`, me), true)
  assertEquals(ownBackup(`backups/00000000-0000-0000-0000-0000000000d2/${file}`, me), false)
  assertEquals(ownBackup(`backups/${me}/${file}/../x`, me), false)
  assertEquals(ownBackup(`${me}/${me}/${file}/f1`, me), false)
  assertEquals(ownBackup(null, me), false)
})
