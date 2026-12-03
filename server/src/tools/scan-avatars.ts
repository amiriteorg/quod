/**
 * One-off: check every stored avatar against the upload rules in src/images.ts (well formed, at
 * most 1024 px a side) and list the ones that fail. With --clear, delete those images and reset
 * their owners' avatar version, so profiles fall back to the sticker. Lists only by default.
 *
 *   bun run src/tools/scan-avatars.ts <database file> [--clear]
 *
 * In the container: docker compose exec api bun run src/tools/scan-avatars.ts /data/quod.sqlite
 * Exits 0 when the scan ran (whether or not anything failed), 2 on a usage or schema error.
 */

import { Database } from 'bun:sqlite'
import { SCHEMA_VERSION } from '../db.ts'
import { eraseAvatar, erasuresPathFor, exportErasures } from '../erasures.ts'
import { avatarImage, imageInfo, MAX_IMAGE_SIDE } from '../images.ts'

function usage(message: string): never {
  console.error(message)
  console.error('usage: bun run src/tools/scan-avatars.ts <database file> [--clear]')
  process.exit(2)
}

const args = process.argv.slice(2)
const clear = args.includes('--clear')
const paths = args.filter((arg) => !arg.startsWith('--'))
if (paths.length !== 1 || args.some((arg) => arg.startsWith('--') && arg !== '--clear')) usage('Give one database file.')
const path = paths[0] ?? ''

let db: Database
try {
  db = clear ? new Database(path, { readwrite: true, create: false, strict: true }) : new Database(path, { readonly: true, strict: true })
} catch (error) {
  usage(`Cannot open ${path}: ${error instanceof Error ? error.message : String(error)}`)
}
db.run('PRAGMA busy_timeout = 5000')

let version = 0
try {
  version = db.query<{ v: number | null }, []>('SELECT MAX(version) AS v FROM schema_version').get()?.v ?? 0
} catch {
  version = 0
}
if (version !== SCHEMA_VERSION) {
  usage(`${path} is at schema version ${version}; this tool expects ${SCHEMA_VERSION}. Run it with the server version that matches.`)
}

type Row = { user_id: number; username: string; type: string; image: Uint8Array }
const failing: Array<{ id: number; line: string }> = []
let total = 0
for (const row of db
  .query<Row, []>('SELECT a.user_id, u.username, a.type, a.image FROM avatars a JOIN users u ON u.id = a.user_id ORDER BY u.username')
  .iterate()) {
  total++
  if (avatarImage(row.image)) continue
  const info = imageInfo(row.image)
  const reason = info ? `${info.width}x${info.height} px` : 'malformed'
  failing.push({ id: row.user_id, line: `${row.username}\t${row.type}\t${row.image.byteLength} bytes\t${reason}` })
}

for (const { line } of failing) console.log(line)
console.log(`${failing.length} of ${total} avatars fail the check (malformed, or over ${MAX_IMAGE_SIDE} px a side).`)

if (clear && failing.length > 0) {
  db.run('PRAGMA foreign_keys = ON')
  // Zero the freed pages, as the server does, so the removed images leave no trace in the file.
  db.run('PRAGMA secure_delete = ON')
  // Each removal leaves an erasure note, so a restored backup does not bring the image back.
  const now = Date.now()
  db.transaction(() => {
    for (const { id } of failing) eraseAvatar(db, id, now)
  })()
  const erasuresPath = erasuresPathFor(path)
  if (erasuresPath) exportErasures(db, erasuresPath)
  console.log(`Cleared ${failing.length}.`)
} else if (failing.length > 0) {
  console.log('Nothing changed. Run again with --clear to remove them.')
}
db.close()
