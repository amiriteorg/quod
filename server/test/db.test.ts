import { Database } from 'bun:sqlite'
import { afterEach, describe, expect, test } from 'bun:test'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { migrate, openDatabase, SCHEMA_VERSION } from '../src/db.ts'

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
