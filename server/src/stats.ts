/**
 * Authoritative server-side reconciliation of player stats (solved count, streaks, best times)
 * against verified rows in `scores`, plus timezone-safe decay of stale streaks.
 */

import type { Database } from 'bun:sqlite'
import { DAY_MS, dayNumber, HOUR_MS, utcDayNumber } from './dates.ts'
import type { Difficulty } from './engine/grader.ts'
import { minimumBestSeconds } from './puzzles.ts'
import { DIFFICULTIES, EMPTY_STATS, type Stats } from './validation.ts'

const STALE_STREAK_MS = 48 * HOUR_MS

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

/** The latest day in a set of day numbers, and how many consecutive days end on it. */
export function runToLatest(dayNums: readonly number[]): { day: number | null; run: number } {
  if (dayNums.length === 0) return { day: null, run: 0 }
  const set = new Set(dayNums)
  const day = Math.max(...set)
  let run = 0
  while (set.has(day - run)) run++
  return { day, run }
}

/**
 * A verified streak ending on `day` stays alive until the following day has ended everywhere:
 * day + 1 ends in UTC-12 at (day + 1) + 36 h, which is day + 60 h from its UTC midnight.
 */
const STREAK_ALIVE_MS = DAY_MS + 36 * HOUR_MS

export function publicStreak(day: number | null, run: number, nowMs: number): number {
  return day !== null && nowMs < day * DAY_MS + STREAK_ALIVE_MS ? run : 0
}

/** The same rule as `publicStreak`, as SQL over the users columns, for ranking. */
export const PUBLIC_STREAK_SQL = `CASE WHEN verified_streak_day IS NOT NULL AND verified_streak_day * ${DAY_MS} + ${STREAK_ALIVE_MS} > $now THEN verified_streak_run ELSE 0 END`

/** The first day of the app's daily archive: no local streak can be older. */
const FIRST_ARCHIVE_DAY = dayNumber('2024-01-01') ?? 0
/** Generous: about one solve every three minutes, around the clock. */
const SOLVES_PER_DAY = 500

/**
 * Bound client-reported stats to what is possible: bests no faster than the time floor of their
 * difficulty, streaks no longer than the days since the archive began (to tomorrow, for UTC+14),
 * and solves no more than SOLVES_PER_DAY for each day since the account was created.
 */
export function clampReported(stats: Stats, joined: string, nowMs: number): Stats {
  const today = utcDayNumber(nowMs)
  const streakCap = today + 1 - FIRST_ARCHIVE_DAY + 1
  const daysSinceJoining = Math.max(0, today - (dayNumber(joined) ?? today))
  const best = { ...stats.best }
  for (const difficulty of DIFFICULTIES) {
    const value = best[difficulty]
    if (value !== null) best[difficulty] = Math.max(value, minimumBestSeconds(difficulty))
  }
  return {
    ...stats,
    solved: Math.min(stats.solved, SOLVES_PER_DAY * (daysSinceJoining + 1)),
    streak: Math.min(stats.streak, streakCap),
    longestStreak: Math.min(stats.longestStreak, streakCap),
    best,
  }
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

/** Compute verified stats strictly from a player's rows in `scores`, leaving out rows the operator hid. */
export function statsFromScores(
  db: Database,
  userId: number,
  today: number,
): { stats: Stats; latestSubmittedAt: number | null; streakDay: number | null; streakRun: number } {
  const solved =
    db
      .query<{ n: number }, [number]>(
        `SELECT COUNT(*) AS n FROM (SELECT DISTINCT date, difficulty FROM scores WHERE user_id = ? AND hidden_at IS NULL AND ${SUBMITTED_ON_TIME})`,
      )
      .get(userId)?.n ?? 0

  const dayRows = db
    .query<{ date: string }, [number]>(
      `SELECT DISTINCT date FROM scores WHERE user_id = ? AND hidden_at IS NULL AND date = solved_on AND ${SUBMITTED_ON_TIME}`,
    )
    .all(userId)
  const dayNums = dayRows.map((r) => dayNumber(r.date)).filter((d): d is number => d !== null)
  const { current, longest } = streakFromDays(dayNums, today)
  const { day: streakDay, run: streakRun } = runToLatest(dayNums)

  const bestRows = db
    .query<{ difficulty: Difficulty; best: number }, [number]>(
      'SELECT difficulty, MIN(seconds) AS best FROM scores WHERE user_id = ? AND hidden_at IS NULL AND hints = 0 GROUP BY difficulty',
    )
    .all(userId)
  const best: Stats['best'] = { easy: null, medium: null, hard: null }
  for (const row of bestRows) {
    if (DIFFICULTIES.includes(row.difficulty)) best[row.difficulty] = row.best
  }

  const latestSubmittedAt =
    db
      .query<{ at: number | null }, [number]>('SELECT MAX(submitted_at) AS at FROM scores WHERE user_id = ? AND hidden_at IS NULL')
      .get(userId)?.at ?? null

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
    streakDay,
    streakRun,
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
    .query<{ stats: string; stats_updated_at: number | null; joined: string }, [number]>(
      'SELECT stats, stats_updated_at, joined FROM users WHERE id = ?',
    )
    .get(userId)
  if (!row) return EMPTY_STATS

  const today = utcDayNumber(nowMs)
  const { stats: verified, latestSubmittedAt, streakDay, streakRun } = statsFromScores(db, userId, today)
  const reported = options.incoming ?? decayStaleStreak(JSON.parse(row.stats) as Stats, row.stats_updated_at, nowMs)
  const merged = mergeStats(clampReported(reported, row.joined, nowMs), verified)
  const nextUpdatedAt =
    options.incoming !== undefined || options.stampNow
      ? nowMs
      : (row.stats_updated_at ?? latestSubmittedAt)

  db.query(
    `UPDATE users SET stats = $stats, stats_updated_at = $updatedAt,
       verified_solved = $solved, verified_streak_day = $streakDay, verified_streak_run = $streakRun,
       verified_longest_streak = $longest, verified_best = $best
     WHERE id = $id`,
  ).run({
    stats: JSON.stringify(merged),
    updatedAt: nextUpdatedAt,
    solved: verified.solved,
    streakDay,
    streakRun,
    longest: verified.longestStreak,
    best: JSON.stringify(verified.best),
    id: userId,
  })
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
