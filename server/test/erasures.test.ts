import { afterEach, describe, expect, test } from 'bun:test'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openDatabase } from '../src/db.ts'
import { ERASURE_DAYS, eraseAccount, erasuresPathFor, exportErasures, importErasures, reapplyErasures } from '../src/erasures.ts'
import { DAY, START } from './helpers.ts'

const dirs: string[] = []
afterEach(() => {
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
})

function freshDir(): string {
  const dir = mkdtempSync(join(tmpdir(), 'quod-erasures-'))
  dirs.push(dir)
  return dir
}

function addUser(db: ReturnType<typeof openDatabase>, username: string, createdAt: number): number {
  db.query(
    `INSERT INTO users (username, password_hash, joined, created_at, avatar_sticker, avatar_color, title, showcase, tint, stats)
     VALUES (?, 'x', '2026-12-02', ?, 'star', 'tangerine', NULL, '[]', 'tangerine', '{}')`,
  ).run(username, createdAt)
  return db.query<{ id: number }, [string]>('SELECT id FROM users WHERE username = ?').get(username)?.id ?? 0
}

const notes = (db: ReturnType<typeof openDatabase>) => db.query<{ n: number }, []>('SELECT COUNT(*) AS n FROM erasures').get()?.n

describe('erasure notes', () => {
  test('are kept 35 days, then dropped', () => {
    const db = openDatabase(':memory:')
    eraseAccount(db, addUser(db, 'ada', START), START)
    expect(ERASURE_DAYS).toBe(35)
    reapplyErasures(db, START + 35 * DAY)
    expect(notes(db)).toBe(1)
    reapplyErasures(db, START + 35 * DAY + 1)
    expect(notes(db)).toBe(0)
  })

  test('deleting an account that does not exist writes no note', () => {
    const db = openDatabase(':memory:')
    expect(eraseAccount(db, 42, START)).toBe(false)
    expect(notes(db)).toBe(0)
  })

  test('an export with unreadable lines still adds the readable ones', () => {
    const db = openDatabase(':memory:')
    const path = join(freshDir(), 'erasures.json')
    writeFileSync(
      path,
      [
        JSON.stringify({ kind: 'account', user: 7, detail: String(START), at: START }),
        'not json',
        JSON.stringify({ kind: 'session', user: 7, detail: 'x', at: START }),
        JSON.stringify({ kind: 'account', user: 7, detail: 'yesterday', at: START }),
        JSON.stringify({ kind: 'avatar', user: 0, detail: 'abc', at: START }),
        '',
      ].join('\n'),
    )
    expect(importErasures(db, path)).toEqual({ added: 1, skipped: 4 })
    expect(importErasures(db, path)).toEqual({ added: 0, skipped: 4 })
  })

  test('a missing export adds nothing', () => {
    const db = openDatabase(':memory:')
    expect(importErasures(db, join(freshDir(), 'erasures.json'))).toEqual({ added: 0, skipped: 0 })
  })

  test('an export is rewritten only when the notes changed, and reads back the same', () => {
    const db = openDatabase(':memory:')
    const path = join(freshDir(), 'erasures.json')
    expect(exportErasures(db, path)).toBe(true)
    expect(exportErasures(db, path)).toBe(false)
    eraseAccount(db, addUser(db, 'ada', START), START + 1)
    expect(exportErasures(db, path)).toBe(true)

    const copy = openDatabase(':memory:')
    expect(importErasures(copy, path)).toEqual({ added: 1, skipped: 0 })
    expect(readFileSync(path, 'utf8')).toBe(`${JSON.stringify({ kind: 'account', user: 1, detail: String(START), at: START + 1 })}\n`)
  })

  test('live next to the database file', () => {
    expect(erasuresPathFor('/data/quod.sqlite')).toBe('/data/erasures.json')
    expect(erasuresPathFor(':memory:')).toBeUndefined()
  })
})
