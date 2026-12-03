/**
 * Erasures: what a deletion has to keep deleted if an older copy of the database is ever restored.
 *
 * Deleting an account, and removing or replacing an avatar image, writes a note in the same
 * transaction. After each change the notes are exported to `erasures.json` next to the database.
 * The backup job uploads that file within a minute (deploy/backup.sh) and every night. Every server
 * start imports the file and applies all notes again. A restored backup, which predates some
 * deletions, therefore forgets them again before it serves a request.
 *
 * Notes are kept 35 days, longer than any backup: R2 deletes each copy after 30 days, and the backup
 * job deletes the pre-deploy copies after 30. A note names no one. An account's note holds its
 * internal id and creation time; the id alone could match a later account that reused it. An avatar's
 * note holds the user id and the random version that was erased.
 */

import type { Database } from 'bun:sqlite'
import { closeSync, fsyncSync, openSync, readFileSync, renameSync, writeSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { deleteAccount } from './profiles.ts'

export const ERASURE_DAYS = 35
const KEEP_MS = ERASURE_DAYS * 24 * 60 * 60 * 1000

export type Erasure = { kind: 'account' | 'avatar'; user: number; detail: string; at: number }

/** Where the notes are exported for a database file; none for an in-memory one. */
export function erasuresPathFor(databasePath: string): string | undefined {
  return databasePath === ':memory:' ? undefined : join(dirname(databasePath), 'erasures.json')
}

function note(db: Database, kind: Erasure['kind'], user: number, detail: string, at: number): void {
  db.query('INSERT OR IGNORE INTO erasures (kind, user_id, detail, at) VALUES (?, ?, ?, ?)').run(kind, user, detail, at)
}

/** Delete an account (see deleteAccount) and note it. Returns whether it existed. */
export function eraseAccount(db: Database, userId: number, now: number): boolean {
  return db.transaction(() => {
    const row = db.query<{ created_at: number }, [number]>('SELECT created_at FROM users WHERE id = ?').get(userId)
    if (!row) return false
    note(db, 'account', userId, String(row.created_at), now)
    return deleteAccount(db, userId)
  })()
}

/** Remove an account's avatar image and note its version. Returns the version removed, if any. */
export function eraseAvatar(db: Database, userId: number, now: number): string | null {
  return db.transaction(() => {
    const version = avatarVersion(db, userId)
    if (version !== null) note(db, 'avatar', userId, version, now)
    db.query('DELETE FROM avatars WHERE user_id = ?').run(userId)
    db.query('UPDATE users SET avatar_version = NULL WHERE id = ?').run(userId)
    return version
  })()
}

/** Note the avatar version a new upload replaces, if there was one. Call inside the upload's transaction. */
export function noteAvatarReplaced(db: Database, userId: number, now: number): void {
  const version = avatarVersion(db, userId)
  if (version !== null) note(db, 'avatar', userId, version, now)
}

function avatarVersion(db: Database, userId: number): string | null {
  return db.query<{ v: string | null }, [number]>('SELECT avatar_version AS v FROM users WHERE id = ?').get(userId)?.v ?? null
}

/** Drop expired notes and apply the rest again. Returns how many accounts and images they removed. */
export function reapplyErasures(db: Database, now: number): number {
  return db.transaction(() => {
    db.query('DELETE FROM erasures WHERE at < ?').run(now - KEEP_MS)
    const notes = db.query<{ kind: string; user_id: number; detail: string }, []>('SELECT kind, user_id, detail FROM erasures').all()
    let removed = 0
    for (const { kind, user_id: user, detail } of notes) {
      // `changes` counts cascaded rows too, so each note counts once.
      if (kind === 'account') {
        if (db.query('DELETE FROM users WHERE id = ? AND created_at = ?').run(user, Number(detail)).changes > 0) removed++
      } else if (db.query('UPDATE users SET avatar_version = NULL WHERE id = ? AND avatar_version = ?').run(user, detail).changes > 0) {
        db.query('DELETE FROM avatars WHERE user_id = ?').run(user)
        removed++
      }
    }
    return removed
  })()
}

function parseErasure(line: string): Erasure | null {
  let value: unknown
  try {
    value = JSON.parse(line)
  } catch {
    return null
  }
  if (typeof value !== 'object' || value === null) return null
  const { kind, user, detail, at } = value as Record<string, unknown>
  if (kind !== 'account' && kind !== 'avatar') return null
  if (typeof user !== 'number' || !Number.isSafeInteger(user) || user < 1) return null
  if (typeof detail !== 'string' || detail.length === 0 || detail.length > 64) return null
  if (kind === 'account' && !/^\d{1,16}$/.test(detail)) return null
  if (typeof at !== 'number' || !Number.isSafeInteger(at) || at < 0) return null
  return { kind, user, detail, at }
}

/**
 * Add the notes in an exported file (one JSON object per line) to the table; a missing file adds
 * none. A line that is not a valid note is skipped and counted, so one bad line cannot stop a start.
 */
export function importErasures(db: Database, path: string): { added: number; skipped: number } {
  let text: string
  try {
    text = readFileSync(path, 'utf8')
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === 'ENOENT') return { added: 0, skipped: 0 }
    throw error
  }
  let added = 0
  let skipped = 0
  db.transaction(() => {
    for (const line of text.split('\n')) {
      if (line.trim() === '') continue
      const erasure = parseErasure(line)
      if (!erasure) {
        skipped++
        continue
      }
      added += db
        .query('INSERT OR IGNORE INTO erasures (kind, user_id, detail, at) VALUES (?, ?, ?, ?)')
        .run(erasure.kind, erasure.user, erasure.detail, erasure.at).changes
    }
  })()
  return { added, skipped }
}

/** Every note, oldest first, one JSON object per line. */
export function erasuresText(db: Database): string {
  return db
    .query<Erasure, []>('SELECT kind, user_id AS user, detail, at FROM erasures ORDER BY at, kind, user_id, detail')
    .all()
    .map((erasure) => `${JSON.stringify(erasure)}\n`)
    .join('')
}

/**
 * Write the notes to `path`, replacing it whole (written to a temporary file, synced, then renamed),
 * unless it already holds exactly them. Returns whether it wrote.
 */
export function exportErasures(db: Database, path: string): boolean {
  const text = erasuresText(db)
  try {
    if (readFileSync(path, 'utf8') === text) return false
  } catch {
    // Missing or unreadable: write it.
  }
  const temp = `${path}.${process.pid}.tmp`
  const fd = openSync(temp, 'w', 0o600)
  try {
    writeSync(fd, text)
    fsyncSync(fd)
  } finally {
    closeSync(fd)
  }
  renameSync(temp, path)
  return true
}

/**
 * At startup: import the exported notes when there is a file (it may be newer than a restored
 * database), apply every note again, drop expired ones and export the result.
 */
export function settleErasures(db: Database, path: string | undefined, now: number): { added: number; skipped: number; removed: number; kept: number } {
  const imported = path ? importErasures(db, path) : { added: 0, skipped: 0 }
  const removed = reapplyErasures(db, now)
  if (path) exportErasures(db, path)
  const kept = db.query<{ n: number }, []>('SELECT COUNT(*) AS n FROM erasures').get()?.n ?? 0
  return { ...imported, removed, kept }
}
