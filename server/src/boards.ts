/**
 * Daily leaderboards, as seen by one viewer: best ranked time per player, ordered by seconds,
 * then mistakes, then earliest submission (user id breaks exact ties). Players with a block
 * in either direction are left out, so ranks are positions on the board the viewer sees.
 * Scores the operator hid, and suspended players, are left out of every board, the public one
 * included.
 */

import type { Database } from 'bun:sqlite'
import type { Difficulty } from './engine/grader.ts'
import { notBlockedSql } from './profiles.ts'
import type { Avatar } from './validation.ts'

export type Scope = 'global' | 'friends'

export type LeaderboardEntry = {
  rank: number
  username: string
  avatar: Avatar
  title: string | null
  tint: string
  seconds: number
  mistakes: number
}

export type BoardQuery = { viewer: number; date: string; difficulty: Difficulty; scope: Scope }

type EntryRow = {
  rank: number
  username: string
  avatar_sticker: string
  avatar_color: string
  avatar_frame: string
  avatar_version: string | null
  title: string | null
  tint: string
  seconds: number
  mistakes: number
}

type BoardParams = { viewer: number; date: string; difficulty: Difficulty }

/** Rows any board may show: not hidden, and not a suspended player's (src/tools/admin.ts). */
const SHOWN =
  's.hidden_at IS NULL AND NOT EXISTS (SELECT 1 FROM users x WHERE x.id = s.user_id AND x.suspended_at IS NOT NULL)'

const FRIENDS_ONLY =
  'AND (s.user_id = $viewer OR EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = $viewer AND f.friend_id = s.user_id))'

function boardCte(scope: Scope): string {
  return `WITH board AS (
    SELECT s.user_id, s.seconds, s.mistakes, s.submitted_at
    FROM scores s
    WHERE s.date = $date AND s.difficulty = $difficulty AND s.ranked = 1 AND ${SHOWN}
      AND ${notBlockedSql('s.user_id')}
      ${scope === 'friends' ? FRIENDS_ONLY : ''}
  )`
}

const ENTRY_COLUMNS =
  'u.username, u.avatar_sticker, u.avatar_color, u.avatar_frame, u.avatar_version, u.title, u.tint, b.seconds, b.mistakes'

function params({ viewer, date, difficulty }: BoardQuery): BoardParams {
  return { viewer, date, difficulty }
}

function toEntry(row: EntryRow): LeaderboardEntry {
  return {
    rank: row.rank,
    username: row.username,
    avatar: {
      sticker: row.avatar_sticker,
      color: row.avatar_color,
      frame: row.avatar_frame,
      imageVersion: row.avatar_version,
    },
    title: row.title,
    tint: row.tint,
    seconds: row.seconds,
    mistakes: row.mistakes,
  }
}

/** Rank the whole board, keep the top `limit`, and only then join users for those rows. */
function topOfBoard(limit: number): string {
  return `, top AS (
    SELECT b.user_id, b.seconds, b.mistakes,
           ROW_NUMBER() OVER (ORDER BY b.seconds, b.mistakes, b.submitted_at, b.user_id) AS rank
    FROM board b
    ORDER BY rank LIMIT ${Math.trunc(limit)}
  )
  SELECT b.rank, ${ENTRY_COLUMNS}
  FROM top b JOIN users u ON u.id = b.user_id
  ORDER BY b.rank`
}

export function boardEntries(db: Database, query: BoardQuery, limit: number): LeaderboardEntry[] {
  const sql = `${boardCte(query.scope)}${topOfBoard(limit)}`
  return db.query<EntryRow, BoardParams>(sql).all(params(query)).map(toEntry)
}

export function boardTotal(db: Database, query: BoardQuery): number {
  const sql = `${boardCte(query.scope)} SELECT COUNT(*) AS total FROM board`
  return db.query<{ total: number }, BoardParams>(sql).get(params(query))?.total ?? 0
}

const PUBLIC_BOARD = `WITH board AS (
    SELECT s.user_id, s.seconds, s.mistakes, s.submitted_at
    FROM scores s
    WHERE s.date = $date AND s.difficulty = $difficulty AND s.ranked = 1 AND ${SHOWN}
  )`

export function publicBoardEntries(db: Database, date: string, difficulty: Difficulty, limit: number): LeaderboardEntry[] {
  const sql = `${PUBLIC_BOARD}${topOfBoard(limit)}`
  return db.query<EntryRow, { date: string; difficulty: Difficulty }>(sql).all({ date, difficulty }).map(toEntry)
}

export function publicBoardTotal(db: Database, date: string, difficulty: Difficulty): number {
  const sql = `${PUBLIC_BOARD} SELECT COUNT(*) AS total FROM board`
  return db.query<{ total: number }, { date: string; difficulty: Difficulty }>(sql).get({ date, difficulty })?.total ?? 0
}

/** The viewer's own entry, wherever it falls on the board, or null without a ranked score. */
export function boardEntryFor(db: Database, query: BoardQuery): LeaderboardEntry | null {
  const sql = `${boardCte(query.scope)}
    SELECT 1 + (
      SELECT COUNT(*) FROM board o
      WHERE (o.seconds, o.mistakes, o.submitted_at, o.user_id) < (b.seconds, b.mistakes, b.submitted_at, b.user_id)
    ) AS rank, ${ENTRY_COLUMNS}
    FROM board b JOIN users u ON u.id = b.user_id
    WHERE b.user_id = $viewer`
  const row = db.query<EntryRow, BoardParams>(sql).get(params(query))
  return row ? toEntry(row) : null
}
