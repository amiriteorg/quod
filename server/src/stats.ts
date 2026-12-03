/**
 * Authoritative server-side reconciliation of player stats (solved count, streaks, best times)
 * against verified rows in `scores`, plus timezone-safe decay of stale streaks.
 */

import type { Database } from 'bun:sqlite'
import { dayNumber, utcDayNumber } from './dates.ts'
import type { Difficulty } from './engine/grader.ts'
import { DIFFICULTIES, EMPTY_STATS, type Stats } from './validation.ts'

const STALE_STREAK_MS = 48 * 3_600_000

/** Current and longest streak from a set of day numbers (days since 1970-01-01). */
export function streakFromDays(dayNums: readonly number[], today: number): { current: number; longest: number } {
  const unique = Array.from(new Set(dayNums)).sort((a, b) => a - b)
  if (unique.length === 0) return { current: 0, longest: 0 }

  let longest = 0
  let run = 0
  let prev: number | null = null
  for (const d of unique) {
    run = prev !== null && d === prev + 1 ? run + 1 : 1
    prev = d
    if (run > longest) longest = run
  }

  const set = new Set(unique)
  // Allow today + 1 for UTC+ timezones whose local calendar day is ahead of UTC, and today - 1
  // because a streak stays alive until the player misses a full day.
  let cursor: number | null = null
  if (set.has(today + 1)) cursor = today + 1
  else if (set.has(today)) cursor = today
  else if (set.has(today - 1)) cursor = today - 1

  let current = 0
  while (cursor !== null && set.has(cursor)) {
    current += 1
    cursor -= 1
  }
  return { current, longest }
}

/** Decay a reported streak to 0 when no stats/score update has occurred for 2+ UTC days and >= 48h. */
export function decayStaleStreak(stats: Stats, updatedAt: number | null, nowMs: number): Stats {
  if (stats.streak <= 0 || updatedAt === null) return stats
  const daysElapsed = utcDayNumber(nowMs) - utcDayNumber(updatedAt)
  if (daysElapsed >= 2 && nowMs - updatedAt >= STALE_STREAK_MS) {
    return { ...stats, streak: 0 }
  }
  return stats
}

/**
 * SQL predicate: the row was submitted while its date was still current somewhere, or soon after:
 * from D - 14 h (UTC+14) to D + 36 h (UTC-12), plus the 48 h the app's offline queue holds a
 * solve. Past dailies back-submitted later stay as history but build no streak or solve count.
 */
const SUBMITTED_ON_TIME = `submitted_at BETWEEN CAST(strftime('%s', date) AS INTEGER) * 1000 - ${14 * 3_600_000}
                          AND CAST(strftime('%s', date) AS INTEGER) * 1000 + ${(36 + 48) * 3_600_000}`

/** Compute verified stats strictly from a player's rows in `scores`. */
export function statsFromScores(
  db: Database,
  userId: number,
  today: number,
): { stats: Stats; latestSubmittedAt: number | null } {
  const solved =
    db
      .query<{ n: number }, [number]>(
        `SELECT COUNT(*) AS n FROM (SELECT DISTINCT date, difficulty FROM scores WHERE user_id = ? AND ${SUBMITTED_ON_TIME})`,
      )
      .get(userId)?.n ?? 0

  const dayRows = db
    .query<{ date: string }, [number]>(
      `SELECT DISTINCT date FROM scores WHERE user_id = ? AND date = solved_on AND ${SUBMITTED_ON_TIME}`,
    )
    .all(userId)
  const dayNums = dayRows.map((r) => dayNumber(r.date)).filter((d): d is number => d !== null)
  const { current, longest } = streakFromDays(dayNums, today)

  const bestRows = db
    .query<{ difficulty: Difficulty; best: number }, [number]>(
      'SELECT difficulty, MIN(seconds) AS best FROM scores WHERE user_id = ? AND hints = 0 GROUP BY difficulty',
    )
    .all(userId)
  const best: Stats['best'] = { easy: null, medium: null, hard: null }
  for (const row of bestRows) {
    if (DIFFICULTIES.includes(row.difficulty)) best[row.difficulty] = row.best
  }

  const latestSubmittedAt =
    db.query<{ at: number | null }, [number]>('SELECT MAX(submitted_at) AS at FROM scores WHERE user_id = ?').get(userId)
      ?.at ?? null

  return {
    stats: {
      solved,
      streak: current,
      longestStreak: longest,
      best,
      trophies: 0,
      stickers: 0,
    },
    latestSubmittedAt,
  }
}

function minTime(a: number | null, b: number | null): number | null {
  if (a === null) return b
  if (b === null) return a
  return Math.min(a, b)
}

/** Merge client-reported stats (which include practice solves, trophies and stickers) with verified daily score stats. */
export function mergeStats(reported: Stats, verified: Stats): Stats {
  const streak = Math.max(reported.streak, verified.streak)
  return {
    solved: Math.max(reported.solved, verified.solved),
    streak,
    longestStreak: Math.max(reported.longestStreak, verified.longestStreak, streak),
    best: {
      easy: minTime(reported.best.easy, verified.best.easy),
      medium: minTime(reported.best.medium, verified.best.medium),
      hard: minTime(reported.best.hard, verified.best.hard),
    },
    trophies: reported.trophies,
    stickers: reported.stickers,
  }
}

/**
 * Reconcile a user's persisted `users.stats` with their verified rows in `scores`.
 * When `incoming` is provided (from PUT /me/stats), merges it with verified daily scores and stamps `nowMs`.
 * When `incoming` is omitted (from POST /scores or startup backfill), merges existing stored stats with verified scores.
 */
export function reconcileUserStats(
  db: Database,
  userId: number,
  nowMs: number,
  options: { incoming?: Stats; stampNow?: boolean } = {},
): Stats {
  const row = db
    .query<{ stats: string; stats_updated_at: number | null }, [number]>(
      'SELECT stats, stats_updated_at FROM users WHERE id = ?',
    )
    .get(userId)
  if (!row) return EMPTY_STATS

  const today = utcDayNumber(nowMs)
  const { stats: verified, latestSubmittedAt } = statsFromScores(db, userId, today)
  const base = options.incoming ?? decayStaleStreak(JSON.parse(row.stats) as Stats, row.stats_updated_at, nowMs)
  const merged = mergeStats(base, verified)
  const nextUpdatedAt =
    options.incoming !== undefined || options.stampNow
      ? nowMs
      : (row.stats_updated_at ?? latestSubmittedAt)

  db.query('UPDATE users SET stats = ?, stats_updated_at = ? WHERE id = ?').run(
    JSON.stringify(merged),
    nextUpdatedAt,
    userId,
  )
  return merged
}

/** Backfill/reconcile every user that has verified scores on startup so stats never lag behind `scores`. */
export function reconcileAllUserStats(db: Database, nowMs: number): void {
  const ids = db.query<{ user_id: number }, []>('SELECT DISTINCT user_id FROM scores').all()
  if (ids.length === 0) return
  db.transaction(() => {
    for (const { user_id } of ids) {
      reconcileUserStats(db, user_id, nowMs)
    }
  })()
}
