import { Database } from 'bun:sqlite'
import { afterEach, describe, expect, test } from 'bun:test'
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createApp } from '../src/app.ts'
import { migrate, openDatabase, SCHEMA_VERSION, statementsOf } from '../src/db.ts'
import { PASSWORD } from './helpers.ts'
import { jpegWithComment } from './images.ts'

const dirs: string[] = []
afterEach(() => {
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
})

describe('database', () => {
  test('migrates once and records the version', () => {
    const db = openDatabase(':memory:')
    expect(SCHEMA_VERSION).toBeGreaterThanOrEqual(1)
    expect(db.query('SELECT MAX(version) AS v FROM schema_version').get()).toEqual({ v: SCHEMA_VERSION })
    expect(migrate(db)).toBe(SCHEMA_VERSION)
    expect(db.query('SELECT COUNT(*) AS n FROM schema_version').get()).toEqual({ n: SCHEMA_VERSION })
  })

  test('enables foreign keys and WAL on a file database', () => {
    const dir = mkdtempSync(join(tmpdir(), 'quod-db-'))
    dirs.push(dir)
    const path = join(dir, 'quod.sqlite')
    const db = openDatabase(path)
    expect(db.query('PRAGMA journal_mode').get()).toEqual({ journal_mode: 'wal' })
    expect(db.query('PRAGMA foreign_keys').get()).toEqual({ foreign_keys: 1 })
    db.close()
    const reopened = openDatabase(path)
    expect(reopened.query('SELECT COUNT(*) AS n FROM schema_version').get()).toEqual({ n: SCHEMA_VERSION })
    reopened.close()
  })

  test('refuses a database from a newer server', () => {
    const db = new Database(':memory:', { strict: true })
    migrate(db)
    db.query('INSERT INTO schema_version (version, applied_at) VALUES (?, 0)').run(SCHEMA_VERSION + 1)
    expect(() => migrate(db)).toThrow(/newer/)
  })
})

test('migrations run one statement at a time, so a failing statement fails the migration', () => {
  expect(statementsOf('-- note\nCREATE TABLE a (x);\n  CREATE INDEX ai ON a(x);\n  -- trailing\n')).toEqual([
    '-- note\nCREATE TABLE a (x)',
    'CREATE INDEX ai ON a(x)',
  ])
})

describe('avatars table migration', () => {
  const PIXELS = new Uint8Array([1, 2, 3, 4])

  function atVersion3(): Database {
    const db = new Database(':memory:', { strict: true })
    db.run('PRAGMA foreign_keys = ON')
    migrate(db, 3)
    const insert = db.query(
      `INSERT INTO users (username, password_hash, joined, created_at, avatar_sticker, avatar_color, showcase, tint, stats,
                          avatar_image, avatar_image_type, avatar_version)
       VALUES (?, 'x', '2026-12-01', 0, 'pencil', 'tangerine', '[]', 'tangerine', '{}', ?, ?, ?)`,
    )
    insert.run('ada', PIXELS, 'image/png', 'v1')
    insert.run('bob', null, null, null)
    return db
  }

  test('moves stored images out of users into avatars, which cascade with the user', () => {
    const db = atVersion3()
    migrate(db)
    expect(db.query('SELECT u.username, a.type, a.image, u.avatar_version FROM avatars a JOIN users u ON u.id = a.user_id').all()).toEqual([
      { username: 'ada', type: 'image/png', image: PIXELS, avatar_version: 'v1' },
    ])
    const columns = db.query<{ name: string }, []>('PRAGMA table_info(users)').all().map((column) => column.name)
    expect(columns).not.toContain('avatar_image')
    expect(columns).not.toContain('avatar_image_type')
    db.run("DELETE FROM users WHERE username = 'ada'")
    expect(db.query('SELECT COUNT(*) AS n FROM avatars').get()).toEqual({ n: 0 })
  })

  test('a migration that fails part-way leaves the database as it was', () => {
    const db = atVersion3()
    // An index on the old column makes the last statement (DROP COLUMN) fail, after the avatars
    // table was created and filled and the image column dropped.
    db.run('CREATE INDEX users_avatar_type ON users(avatar_image_type)')
    expect(() => migrate(db)).toThrow()
    expect(db.query('SELECT MAX(version) AS v FROM schema_version').get()).toEqual({ v: 3 })
    expect(db.query("SELECT name FROM sqlite_master WHERE name = 'avatars'").get()).toBeNull()
    expect(db.query("SELECT avatar_image FROM users WHERE username = 'ada'").get()).toEqual({ avatar_image: PIXELS })
  })
})

describe('deleted data does not linger in the database file', () => {
  const MARKER = 'AVATAR-RESIDUE-MARKER-'

  async function residueAfter(remove: 'account' | 'avatar'): Promise<number> {
    const dir = mkdtempSync(join(tmpdir(), 'quod-residue-'))
    dirs.push(dir)
    const path = join(dir, 'quod.sqlite')
    const db = openDatabase(path)
    const app = createApp({ db, log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })
    const call = async (method: string, route: string, body?: RequestInit['body'], token?: string) =>
      app(new Request(`http://quod.test/v1${route}`, { method, body, headers: token ? { Authorization: `Bearer ${token}` } : {} }))
    const registered = await call('POST', '/auth/register', JSON.stringify({ username: 'leaver', password: PASSWORD }))
    const { token } = (await registered.json()) as { token: string }
    const avatar = jpegWithComment(new TextEncoder().encode(MARKER.repeat(2000)))
    expect((await call('PUT', '/me/avatar', avatar, token)).status).toBe(200)
    db.run('PRAGMA wal_checkpoint(TRUNCATE)')
    const removed =
      remove === 'account'
        ? await call('DELETE', '/me', JSON.stringify({ password: PASSWORD }), token)
        : await call('DELETE', '/me/avatar', undefined, token)
    expect(removed.status).toBe(remove === 'account' ? 204 : 200)
    db.run('PRAGMA wal_checkpoint(TRUNCATE)')
    const copies = (file: string) => (existsSync(file) ? readFileSync(file).toString('latin1').split(MARKER).length - 1 : 0)
    const left = copies(path) + copies(`${path}-wal`)
    db.close()
    return left
  }

  test('secure_delete is on', () => {
    expect(openDatabase(':memory:').query('PRAGMA secure_delete').get()).toEqual({ secure_delete: 1 })
  })

  test('deleting the account leaves none of the avatar behind', async () => {
    expect(await residueAfter('account')).toBe(0)
  })

  test('removing the avatar leaves none of it behind', async () => {
    expect(await residueAfter('avatar')).toBe(0)
  })
})

describe('moderation migration', () => {
  function atVersion5(): Database {
    const db = new Database(':memory:', { strict: true })
    db.run('PRAGMA foreign_keys = ON')
    migrate(db, 5)
    const user = db.query(
      `INSERT INTO users (id, username, password_hash, joined, created_at, avatar_sticker, avatar_color, showcase, tint, stats)
       VALUES (?, ?, 'x', '2026-12-01', 0, 'pencil', 'tangerine', '[]', 'tangerine', '{}')`,
    )
    user.run(1, 'ada')
    user.run(2, 'bob')
    db.run(
      `INSERT INTO scores (user_id, date, difficulty, ranked, seconds, mistakes, hints, solved_on, submitted_at)
       VALUES (1, '2026-12-01', 'medium', 1, 402, 0, 0, '2026-12-01', 0)`,
    )
    db.run(`INSERT INTO reports (reporter_id, reported_id, reported_username, reason, created_at) VALUES (1, 2, 'bob', 'spam', 0)`)
    return db
  }

  const columnsOf = (db: Database, table: string) =>
    db.query<{ name: string }, []>(`PRAGMA table_info(${table})`).all().map((column) => column.name)

  test('adds suspension, hidden and resolution columns, empty on existing rows', () => {
    const db = atVersion5()
    expect(migrate(db)).toBe(SCHEMA_VERSION)
    expect(db.query('SELECT username, suspended_at, suspension_note FROM users ORDER BY id').all()).toEqual([
      { username: 'ada', suspended_at: null, suspension_note: null },
      { username: 'bob', suspended_at: null, suspension_note: null },
    ])
    expect(db.query('SELECT seconds, hidden_at FROM scores').all()).toEqual([{ seconds: 402, hidden_at: null }])
    expect(db.query('SELECT reason, resolved_at, resolution FROM reports').all()).toEqual([
      { reason: 'spam', resolved_at: null, resolution: null },
    ])
  })

  test('a migration that fails part-way leaves the database as it was', () => {
    const db = atVersion5()
    // A column the migration's last statement adds already exists, so that statement fails after
    // the users and scores columns were added.
    db.run('ALTER TABLE reports ADD COLUMN resolution TEXT')
    expect(() => migrate(db)).toThrow()
    expect(db.query('SELECT MAX(version) AS v FROM schema_version').get()).toEqual({ v: 5 })
    expect(columnsOf(db, 'users')).not.toContain('suspended_at')
    expect(columnsOf(db, 'scores')).not.toContain('hidden_at')
    expect(columnsOf(db, 'reports')).not.toContain('resolved_at')
  })
})
