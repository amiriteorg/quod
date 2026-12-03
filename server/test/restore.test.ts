/**
 * Restoring a backup must not bring back what players deleted after it was made (src/erasures.ts).
 * These run the server on real database files, back up with VACUUM INTO as deploy/backup.sh does,
 * and start a server on the copy beside the erasures.json the live server kept.
 */

import type { Database } from 'bun:sqlite'
import { afterEach, describe, expect, test } from 'bun:test'
import { mkdtempSync, readdirSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openDatabase } from '../src/db.ts'
import { expectError, type Harness, MINUTE, PASSWORD, setup, START } from './helpers.ts'
import { png, REAL_JPEG } from './images.ts'

const dirs: string[] = []
afterEach(() => {
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
})

function freshDir(): string {
  const dir = mkdtempSync(join(tmpdir(), 'quod-restore-'))
  dirs.push(dir)
  return dir
}

/** A server on `file` in `dir`, exporting erasure notes beside it as the production server does. */
function serverOn(dir: string, file: string, start = START): Harness {
  return setup({ db: openDatabase(join(dir, file)), erasuresPath: join(dir, 'erasures.json'), start })
}

function backUp(db: Database, dir: string, file: string): void {
  db.query('VACUUM INTO ?').run(join(dir, file))
}

function users(db: Database, username: string): number {
  return db.query<{ n: number }, [string]>('SELECT COUNT(*) AS n FROM users WHERE username = ?').get(username)?.n ?? -1
}

function avatarOf(db: Database, username: string): { version: string | null; images: number } {
  const row = db
    .query<{ version: string | null; images: number }, [string]>(
      'SELECT u.avatar_version AS version, (SELECT COUNT(*) FROM avatars a WHERE a.user_id = u.id) AS images FROM users u WHERE u.username = ?',
    )
    .get(username)
  if (!row) throw new Error(`no user ${username}`)
  return row
}

async function upload(h: Harness, token: string, image: Uint8Array): Promise<string> {
  const reply = await h.app(new Request('http://test/v1/me/avatar', { method: 'PUT', headers: { Authorization: `Bearer ${token}` }, body: image }))
  expect(reply.status).toBe(200)
  const version = ((await reply.json()) as { profile: { avatar: { imageVersion: unknown } } }).profile.avatar.imageVersion
  if (typeof version !== 'string') throw new Error(`no image version: ${String(version)}`)
  return version
}

describe('restoring a backup', () => {
  test('an account deleted after the backup was made stays deleted', async () => {
    const dir = freshDir()
    const live = serverOn(dir, 'quod.sqlite')
    const ada = await live.register('ada')
    await live.register('bob')
    backUp(live.db, dir, 'backup.sqlite')

    live.advance(MINUTE)
    expect((await live.call('DELETE', '/v1/me', { token: ada.token, body: { password: PASSWORD } })).status).toBe(204)

    const restored = serverOn(dir, 'backup.sqlite', START + 2 * MINUTE)
    expect(users(restored.db, 'ada')).toBe(0)
    expect(users(restored.db, 'bob')).toBe(1)
    // The cascade ran too: ada's session from the backup no longer signs anyone in.
    expectError(await restored.call('GET', '/v1/me', { token: ada.token }), 401, 'unauthorized')
    expectError(await restored.login('ada'), 401, 'invalid_credentials')
  })

  test('a removed or replaced avatar image does not come back', async () => {
    const dir = freshDir()
    const live = serverOn(dir, 'quod.sqlite')
    const ada = await live.register('ada')
    const bob = await live.register('bob')
    const cyd = await live.register('cyd')
    await upload(live, ada.token, REAL_JPEG)
    await upload(live, bob.token, REAL_JPEG)
    const kept = await upload(live, cyd.token, REAL_JPEG)
    backUp(live.db, dir, 'backup.sqlite')

    live.advance(MINUTE)
    await upload(live, ada.token, png(8, 8)) // replaces the image in the backup
    expect((await live.call('DELETE', '/v1/me/avatar', { token: ada.token })).status).toBe(200)
    await upload(live, bob.token, png(8, 8)) // replaces it, and keeps the new one

    const restored = serverOn(dir, 'backup.sqlite', START + 2 * MINUTE)
    expect(avatarOf(restored.db, 'ada')).toEqual({ version: null, images: 0 })
    expect(avatarOf(restored.db, 'bob')).toEqual({ version: null, images: 0 })
    expect(avatarOf(restored.db, 'cyd')).toEqual({ version: kept, images: 1 })
  })

  test('an account that reuses a deleted account’s id is left alone', async () => {
    const dir = freshDir()
    const live = serverOn(dir, 'quod.sqlite')
    await live.register('ada')
    const bob = await live.register('bob')
    const bobId = live.db.query<{ id: number }, []>("SELECT id FROM users WHERE username = 'bob'").get()?.id
    expect((await live.call('DELETE', '/v1/me', { token: bob.token, body: { password: PASSWORD } })).status).toBe(204)
    live.advance(MINUTE)
    await live.register('cyd')
    // SQLite hands the highest id out again once its row is gone.
    expect(live.db.query<{ id: number }, []>("SELECT id FROM users WHERE username = 'cyd'").get()?.id).toBe(bobId)

    // A restart applies every note again; cy is a different account and stays.
    const restarted = serverOn(dir, 'quod.sqlite', START + 2 * MINUTE)
    expect(users(restarted.db, 'cyd')).toBe(1)
    expect((await restarted.login('cyd')).status).toBe(200)
  })

  test('the notes are exported beside the database, replaced whole', async () => {
    const dir = freshDir()
    const live = serverOn(dir, 'quod.sqlite')
    const ada = await live.register('ada')
    const adaId = live.db.query<{ id: number }, []>("SELECT id FROM users WHERE username = 'ada'").get()?.id
    expect(readFileSync(join(dir, 'erasures.json'), 'utf8')).toBe('')

    expect((await live.call('DELETE', '/v1/me', { token: ada.token, body: { password: PASSWORD } })).status).toBe(204)
    const lines = readFileSync(join(dir, 'erasures.json'), 'utf8').trim().split('\n')
    expect(lines.map((line) => JSON.parse(line))).toEqual([{ kind: 'account', user: adaId, detail: String(START), at: START }])
    expect(readdirSync(dir).filter((name) => name.endsWith('.tmp'))).toEqual([])
  })
})
