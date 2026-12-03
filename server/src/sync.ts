/**
 * Cross-device sync: a signed-in player's puzzles in progress (opaque JSON from the app) and
 * finished solve records. Every write takes a change stamp: server time in milliseconds, raised
 * past the user's head (latest stamp) when needed, so stamps only ever grow per user. A reader's
 * cursor is the head it has seen, and every later write lands above it.
 *
 * Pruning a tombstone loses a change, so the newest pruned stamp is kept per user as a horizon.
 * The head never falls below it, and a cursor from before it is answered with everything.
 */

import type { Database } from 'bun:sqlite'
import { DAY_MS, dayNumber } from './dates.ts'
import { isCosmeticId, isIntegerIn, isPlainObject } from './validation.ts'

/** Tombstones older than this are pruned; a cursor older than this gets everything again. */
export const TOMBSTONE_TTL_MS = 30 * DAY_MS
/** The stored JSON of one game. The request body cap (16 KB) bounds it in practice. */
export const MAX_STATE_BYTES = 16 * 1024
export const MAX_RECORD_BYTES = 1024
export const MAX_RECORDS_PER_BATCH = 50
/** What one account may keep, so the write limit alone cannot fill the disk. The app holds a
 *  handful of games in progress; 20,000 solves is years of daily play. */
export const MAX_GAMES_PER_USER = 200
export const MAX_TOMBSTONES_PER_USER = 500
export const MAX_RECORDS_PER_USER = 20_000

const PUZZLE_ID = /^(?:daily:(\d{4}-\d{2}-\d{2}):(?:easy|medium|hard)|practice:(?:easy|medium|hard):[1-9]\d{0,8})$/
/** Candidate bit masks: digits 1-9 as bits 0-8. */
const NOTE_MASK = 0x1ff
const MAX_COUNT = 1_000_000
const MAX_SECONDS = 10_000_000
/** 2100-01-01: anything later is a broken clock, not a solve. */
const MAX_FINISHED_AT = 4_102_444_800_000

const encoder = new TextEncoder()

function byteLength(text: string): number {
  return encoder.encode(text).byteLength
}

/** `daily:2026-12-02:medium` or `practice:hard:14`, as the app's `PuzzleSeed.id` writes them. */
export function isPuzzleId(input: unknown): input is string {
  if (typeof input !== 'string') return false
  const match = PUZZLE_ID.exec(input)
  if (!match) return false
  return match[1] === undefined || dayNumber(match[1]) !== null
}

function isCells(input: unknown, min: number, max: number): boolean {
  return Array.isArray(input) && input.length === 81 && input.every((value) => isIntegerIn(value, min, max))
}

function isCount(input: unknown): boolean {
  return input === undefined || isIntegerIn(input, 0, MAX_COUNT)
}

/**
 * The basic shape of a saved game; the rest is the app's business. The id must match the URL,
 * the givens, values and notes must be 81 cells in range, and the optional fields that are
 * present must be sane. Returns the JSON to store, or null.
 */
export function gameStateText(input: unknown, id: string): string | null {
  if (!isPlainObject(input) || input.id !== id) return null
  if (!isCells(input.givens, 0, 9) || !isCells(input.values, 0, 9) || !isCells(input.notes, 0, NOTE_MASK)) return null
  if (input.solution !== undefined && !isCells(input.solution, 1, 9)) return null
  if (input.autoNotesHidden !== undefined && input.autoNotesHidden !== null && !isCells(input.autoNotesHidden, 0, NOTE_MASK)) return null
  const { elapsed } = input
  if (elapsed !== undefined && (typeof elapsed !== 'number' || !Number.isFinite(elapsed) || elapsed < 0)) return null
  if (!isCount(input.mistakes) || !isCount(input.hintsUsed)) return null
  const text = JSON.stringify(input)
  return byteLength(text) <= MAX_STATE_BYTES ? text : null
}

export type ParsedRecord = { id: string; finishedAt: number; text: string }

/** A finished solve as the app sends it (docs/API.md "Sync"); unknown extra keys are kept. */
export function parseRecord(input: unknown): ParsedRecord | null {
  if (!isPlainObject(input)) return null
  const { id, seconds, mistakes, hints, usedNotes, solvedOn, finishedAt, style, appearance } = input
  if (!isPuzzleId(id)) return null
  if (typeof seconds !== 'number' || !Number.isFinite(seconds) || seconds < 0 || seconds > MAX_SECONDS) return null
  if (!isIntegerIn(mistakes, 0, MAX_COUNT) || !isIntegerIn(hints, 0, MAX_COUNT)) return null
  if (typeof usedNotes !== 'boolean' || dayNumber(solvedOn) === null) return null
  if (!isIntegerIn(finishedAt, 0, MAX_FINISHED_AT)) return null
  if (!isCosmeticId(style) || !isCosmeticId(appearance)) return null
  const text = JSON.stringify(input)
  return byteLength(text) <= MAX_RECORD_BYTES ? { id, finishedAt, text } : null
}

type Head = { head: number; horizon: number }

/** The user's latest change stamp (at least the pruning horizon), or 0 when there is none. */
function headOf(db: Database, userId: number): Head {
  const row = db
    .query<{ latest: number | null; horizon: number | null }, [number, number, number]>(
      `SELECT
         (SELECT MAX(stamp) FROM (
            SELECT MAX(updated_at) AS stamp FROM game_states WHERE user_id = ?1
            UNION ALL
            SELECT MAX(updated_at) AS stamp FROM solve_records WHERE user_id = ?2
          )) AS latest,
         (SELECT pruned_through FROM sync_horizons WHERE user_id = ?3) AS horizon`,
    )
    .get(userId, userId, userId)
  const horizon = row?.horizon ?? 0
  return { head: Math.max(row?.latest ?? 0, horizon), horizon }
}

/** The stamp for a write now: server time, or one past the head if the clock is behind it. */
function nextStamp(db: Database, userId: number, now: number): number {
  return Math.max(now, headOf(db, userId).head + 1)
}

export type PutResult = { ok: true; stamp: number } | { ok: false; reason: 'conflict' | 'full' }

/**
 * Store a game in progress, on condition: `base` is the stamp of the server copy (live or
 * tombstone) the device last saw, or null if it has seen none. If the server's copy is any other,
 * another device wrote in between, and the write is refused as a `conflict`, so no device ever
 * overwrites a copy it has not seen; the app pulls, merges and writes again. A game not yet in
 * progress here is refused as `full` once the player has `MAX_GAMES_PER_USER`.
 */
export function putGame(db: Database, userId: number, id: string, state: string, base: number | null, now: number): PutResult {
  return db.transaction((): PutResult => {
    const row = db
      .query<{ updated_at: number; deleted: number }, [number, string]>(
        'SELECT updated_at, deleted FROM game_states WHERE user_id = ? AND puzzle_id = ?',
      )
      .get(userId, id)
    if (row && row.updated_at !== base) return { ok: false, reason: 'conflict' }
    if (!row || row.deleted === 1) {
      const live = db.query<{ n: number }, [number]>('SELECT COUNT(*) AS n FROM game_states WHERE user_id = ? AND deleted = 0').get(userId)
      if ((live?.n ?? 0) >= MAX_GAMES_PER_USER) return { ok: false, reason: 'full' }
    }
    const stamp = nextStamp(db, userId, now)
    db.query(
      `INSERT INTO game_states (user_id, puzzle_id, state, updated_at, deleted) VALUES (?, ?, ?, ?, 0)
       ON CONFLICT (user_id, puzzle_id) DO UPDATE SET state = excluded.state, updated_at = excluded.updated_at, deleted = 0`,
    ).run(userId, id, state, stamp)
    return { ok: true, stamp }
  })()
}

/** Replace a game with a tombstone (its state is dropped), whether or not it was stored. */
export function deleteGame(db: Database, userId: number, id: string, now: number): number {
  return db.transaction(() => {
    const stamp = nextStamp(db, userId, now)
    db.query(
      `INSERT INTO game_states (user_id, puzzle_id, state, updated_at, deleted) VALUES (?, ?, NULL, ?, 1)
       ON CONFLICT (user_id, puzzle_id) DO UPDATE SET state = NULL, updated_at = excluded.updated_at, deleted = 1`,
    ).run(userId, id, stamp)
    trimTombstones(db, userId)
    return stamp
  })()
}

/** Past `MAX_TOMBSTONES_PER_USER`, the oldest tombstones go early, raising the horizon as pruning does. */
function trimTombstones(db: Database, userId: number): void {
  const over = db
    .query<{ updated_at: number }, [number, number]>(
      `SELECT updated_at FROM game_states WHERE user_id = ? AND deleted = 1
       ORDER BY updated_at DESC LIMIT 1 OFFSET ?`,
    )
    .get(userId, MAX_TOMBSTONES_PER_USER)
  if (!over) return
  db.query(
    `INSERT INTO sync_horizons (user_id, pruned_through) VALUES (?, ?)
     ON CONFLICT (user_id) DO UPDATE SET pruned_through = MAX(pruned_through, excluded.pruned_through)`,
  ).run(userId, over.updated_at)
  db.query('DELETE FROM game_states WHERE user_id = ? AND deleted = 1 AND updated_at <= ?').run(userId, over.updated_at)
}

/**
 * Union the records into the user's: a new id is added; for a known id the earliest `finishedAt`
 * (the first solve) is kept, as the app does with a replay. Only rows that change are re-stamped.
 * Returns false, storing nothing, when the new ids would take the player past `MAX_RECORDS_PER_USER`.
 */
export function addRecords(db: Database, userId: number, records: readonly ParsedRecord[], now: number): boolean {
  return db.transaction(() => {
    const has = db.query('SELECT 1 FROM solve_records WHERE user_id = ? AND record_id = ?')
    const fresh = new Set(records.map((record) => record.id).filter((id) => !has.get(userId, id)))
    if (fresh.size > 0) {
      const held = db.query<{ n: number }, [number]>('SELECT COUNT(*) AS n FROM solve_records WHERE user_id = ?').get(userId)
      if ((held?.n ?? 0) + fresh.size > MAX_RECORDS_PER_USER) return false
    }
    const stamp = nextStamp(db, userId, now)
    const upsert = db.query(
      `INSERT INTO solve_records (user_id, record_id, record, finished_at, updated_at) VALUES (?, ?, ?, ?, ?)
       ON CONFLICT (user_id, record_id) DO UPDATE SET
         record = excluded.record, finished_at = excluded.finished_at, updated_at = excluded.updated_at
       WHERE excluded.finished_at < solve_records.finished_at`,
    )
    for (const record of records) upsert.run(userId, record.id, record.text, record.finishedAt, stamp)
    return true
  })()
}

export type GameChange = { id: string; state: unknown; deleted: boolean; updatedAt: number }

export type Changes = {
  cursor: number
  /** True when this is everything the server holds, not only what changed after `since`. */
  full: boolean
  games: GameChange[]
  records: unknown[]
}

type GameRow = { puzzle_id: string; state: string | null; updated_at: number; deleted: number }

/**
 * Everything that changed after `since`, oldest first. Without a cursor, or with one the server
 * cannot vouch for (from before a pruned tombstone, or ahead of the head, as after a restore from
 * backup), the answer is everything, marked `full` so the app uploads what the server lacks.
 */
export function changesSince(db: Database, userId: number, since: number | null): Changes {
  const { head, horizon } = headOf(db, userId)
  const full = since === null || since < horizon || since > head
  const after = full ? -1 : since
  const games = db
    .query<GameRow, [number, number]>(
      'SELECT puzzle_id, state, updated_at, deleted FROM game_states WHERE user_id = ? AND updated_at > ? ORDER BY updated_at, puzzle_id',
    )
    .all(userId, after)
    .map((row) => ({
      id: row.puzzle_id,
      state: row.state === null ? null : (JSON.parse(row.state) as unknown),
      deleted: row.deleted === 1,
      updatedAt: row.updated_at,
    }))
  const records = db
    .query<{ record: string }, [number, number]>(
      'SELECT record FROM solve_records WHERE user_id = ? AND updated_at > ? ORDER BY updated_at, record_id',
    )
    .all(userId, after)
    .map((row) => JSON.parse(row.record) as unknown)
  return { cursor: head, full, games, records }
}

/** Drop tombstones older than the TTL, raising each owner's horizon first. Returns how many went. */
export function pruneTombstones(db: Database, now: number): number {
  const cutoff = now - TOMBSTONE_TTL_MS
  return db.transaction(() => {
    db.query(
      `INSERT INTO sync_horizons (user_id, pruned_through)
         SELECT user_id, MAX(updated_at) FROM game_states WHERE deleted = 1 AND updated_at < ? GROUP BY user_id
       ON CONFLICT (user_id) DO UPDATE SET pruned_through = MAX(pruned_through, excluded.pruned_through)`,
    ).run(cutoff)
    return db.query('DELETE FROM game_states WHERE deleted = 1 AND updated_at < ?').run(cutoff).changes
  })()
}
