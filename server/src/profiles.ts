/** Users as other players see them, and the relations between two players. */

import type { Database } from 'bun:sqlite'
import { decayStaleStreak, publicStreak } from './stats.ts'
import { EMPTY_STATS, type Avatar, type Stats } from './validation.ts'

export type Profile = {
  username: string
  avatar: Avatar
  title: string | null
  showcase: string[]
  tint: string
  banner: string
  bio: string | null
  stats: Stats
  joined: string
}

export type Relation = 'self' | 'friends' | 'outgoing' | 'incoming' | 'blocked' | 'none'

export type UserRow = {
  id: number
  username: string
  joined: string
  avatar_sticker: string
  avatar_color: string
  avatar_frame: string
  avatar_version: string | null
  title: string | null
  showcase: string
  tint: string
  banner: string
  bio: string | null
  stats: string
  stats_updated_at: number | null
}

/** Select list matching `UserRow` for a `users` table aliased as `u`. */
export const USER_COLUMNS =
  'u.id, u.username, u.joined, u.avatar_sticker, u.avatar_color, u.avatar_frame, u.avatar_version, u.title, u.showcase, u.tint, u.banner, u.bio, u.stats, u.stats_updated_at'

/** What a new account looks like until the player customises it. */
export const DEFAULT_LOOK = {
  avatar: { sticker: 'pencil', color: 'tangerine', frame: 'none', imageVersion: null as string | null },
  tint: 'tangerine',
  banner: 'wash',
  bio: null as string | null,
  showcase: [] as string[],
  stats: EMPTY_STATS,
}

export function toProfile(row: UserRow, nowMs?: number): Profile {
  const parsed = JSON.parse(row.stats) as Stats
  const stats = nowMs === undefined ? parsed : decayStaleStreak(parsed, row.stats_updated_at, nowMs)
  return {
    username: row.username,
    avatar: {
      sticker: row.avatar_sticker,
      color: row.avatar_color,
      frame: row.avatar_frame,
      imageVersion: row.avatar_version,
    },
    title: row.title,
    // Both columns are only ever written from validated values (see validation.ts).
    showcase: JSON.parse(row.showcase) as string[],
    tint: row.tint,
    banner: row.banner,
    bio: row.bio,
    stats,
    joined: row.joined,
  }
}

/** A users row with the verified stats an anonymous viewer is shown. */
export type PublicUserRow = UserRow & {
  verified_solved: number
  verified_streak_day: number | null
  verified_streak_run: number
  verified_longest_streak: number
  verified_best: string | null
}

export const PUBLIC_USER_COLUMNS = `${USER_COLUMNS}, u.verified_solved, u.verified_streak_day, u.verified_streak_run, u.verified_longest_streak, u.verified_best`

/**
 * A profile for anonymous viewers: the same shape, but its stats are only those the server
 * computed from verified daily scores. Trophies and stickers cannot be verified, so they are 0.
 */
export function toPublicProfile(row: PublicUserRow, nowMs: number): Profile {
  const best = row.verified_best === null ? EMPTY_STATS.best : (JSON.parse(row.verified_best) as Stats['best'])
  return {
    ...toProfile(row),
    stats: {
      solved: row.verified_solved,
      streak: publicStreak(row.verified_streak_day, row.verified_streak_run, nowMs),
      longestStreak: row.verified_longest_streak,
      best,
      trophies: 0,
      stickers: 0,
    },
  }
}

export function findUserById(db: Database, id: number): UserRow | null {
  return db.query<UserRow, [number]>(`SELECT ${USER_COLUMNS} FROM users u WHERE u.id = ?`).get(id)
}

/** An account other players may see: it exists and is not suspended. */
export function findActiveUserByName(db: Database, username: string): UserRow | null {
  return db
    .query<UserRow, [string]>(`SELECT ${USER_COLUMNS} FROM users u WHERE u.username = ? AND u.suspended_at IS NULL`)
    .get(username)
}

/**
 * Delete an account, for DELETE /me and the operator's `admin.ts delete-account`. ON DELETE CASCADE
 * removes its avatar, sessions, scores, friendships, requests, blocks and the reports it filed;
 * reports about it keep the username, unlinked. Needs PRAGMA foreign_keys = ON. Returns whether
 * the account existed. (bun:sqlite counts the cascaded rows in `changes` too.)
 */
export function deleteAccount(db: Database, userId: number): boolean {
  return db.query('DELETE FROM users WHERE id = ?').run(userId).changes > 0
}

/** SQL predicate: no block between `$viewer` and the user id in `column`, in either direction. */
export function notBlockedSql(column: string): string {
  return `NOT EXISTS (SELECT 1 FROM blocks k WHERE (k.blocker_id = $viewer AND k.blocked_id = ${column}) OR (k.blocker_id = ${column} AND k.blocked_id = $viewer))`
}

function exists(db: Database, sql: string, a: number, b: number): boolean {
  return db.query<{ found: number }, [number, number]>(sql).get(a, b) !== null
}

export function hasBlocked(db: Database, blocker: number, blocked: number): boolean {
  return exists(db, 'SELECT 1 AS found FROM blocks WHERE blocker_id = ? AND blocked_id = ?', blocker, blocked)
}

export function areFriends(db: Database, a: number, b: number): boolean {
  return exists(db, 'SELECT 1 AS found FROM friendships WHERE user_id = ? AND friend_id = ?', a, b)
}

export function hasRequested(db: Database, from: number, to: number): boolean {
  return exists(db, 'SELECT 1 AS found FROM friend_requests WHERE from_id = ? AND to_id = ?', from, to)
}

export function relationOf(db: Database, viewer: number, target: number): Relation {
  if (viewer === target) return 'self'
  if (hasBlocked(db, viewer, target)) return 'blocked'
  if (areFriends(db, viewer, target)) return 'friends'
  if (hasRequested(db, viewer, target)) return 'outgoing'
  if (hasRequested(db, target, viewer)) return 'incoming'
  return 'none'
}
