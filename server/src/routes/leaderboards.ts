/** GET /leaderboards/:date/:difficulty, GET /public/leaderboards/:date/:difficulty, GET /public/players */

import {
  boardEntries,
  boardEntryFor,
  boardTotal,
  publicBoardEntries,
  publicBoardTotal,
  type BoardQuery,
  type Scope,
} from '../boards.ts'
import { isDate, utcDate } from '../dates.ts'
import type { Deps } from '../deps.ts'
import { HttpError, json } from '../http.ts'
import { PUBLIC_USER_COLUMNS, toPublicProfile, type PublicUserRow } from '../profiles.ts'
import { publicRoute, userRoute, type Ctx, type Route, type UserCtx } from '../router.ts'
import { PUBLIC_STREAK_SQL } from '../stats.ts'
import { isDifficulty } from '../validation.ts'

const DEFAULT_LIMIT = 50
const MAX_LIMIT = 100
const PUBLIC_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Cache-Control': 'public, max-age=15',
}

function parseScope(input: string | null): Scope {
  if (input === null || input === 'global') return 'global'
  if (input === 'friends') return 'friends'
  throw new HttpError('bad_request', 'scope is global or friends.')
}

/** Absent means 50; a number is clamped to 1...100; anything else is a bad request. */
function parseLimit(input: string | null): number {
  if (input === null) return DEFAULT_LIMIT
  if (!/^\d{1,6}$/.test(input)) throw new HttpError('bad_request', 'limit is a whole number.')
  return Math.min(MAX_LIMIT, Math.max(1, Number(input)))
}

function getBoard(deps: Deps, ctx: UserCtx): Response {
  const { date, difficulty } = ctx.params
  if (!isDate(date)) throw new HttpError('bad_request', 'Dates look like 2026-12-02.')
  if (!isDifficulty(difficulty)) throw new HttpError('bad_request', 'difficulty is easy, medium or hard.')
  const scope = parseScope(ctx.url.searchParams.get('scope'))
  const limit = parseLimit(ctx.url.searchParams.get('limit'))
  const query: BoardQuery = { viewer: ctx.session.userId, date, difficulty, scope }
  return json(200, {
    date,
    difficulty,
    scope,
    total: boardTotal(deps.db, query),
    entries: boardEntries(deps.db, query, limit),
    me: boardEntryFor(deps.db, query),
  })
}

function getPublicBoard(deps: Deps, ctx: Ctx): Response {
  const rawDate = ctx.params.date
  const date = rawDate === 'today' ? utcDate(deps.now()) : rawDate
  const difficulty = ctx.params.difficulty
  if (!isDate(date)) throw new HttpError('bad_request', 'Dates look like 2026-12-02 or today.')
  if (!isDifficulty(difficulty)) throw new HttpError('bad_request', 'difficulty is easy, medium or hard.')
  const limit = parseLimit(ctx.url.searchParams.get('limit'))
  return json(
    200,
    {
      date,
      difficulty,
      total: publicBoardTotal(deps.db, date, difficulty),
      entries: publicBoardEntries(deps.db, date, difficulty, limit),
    },
    PUBLIC_HEADERS,
  )
}

/**
 * Players for anonymous viewers (quod.app), ranked by verified daily solves, then the current and
 * longest verified streak. Client-reported stats never rank anyone here and are not shown.
 * Suspended players are left out, and not counted in `total`.
 */
function getPublicPlayers(deps: Deps, ctx: Ctx): Response {
  const limit = parseLimit(ctx.url.searchParams.get('limit'))
  const now = deps.now()
  const total =
    deps.db.query<{ total: number }, []>('SELECT COUNT(*) AS total FROM users WHERE suspended_at IS NULL').get()?.total ?? 0
  // Pick the top ids first, then read the full rows for those only.
  const rows = deps.db
    .query<PublicUserRow, { now: number }>(
      `SELECT ${PUBLIC_USER_COLUMNS} FROM (
         SELECT id, ROW_NUMBER() OVER (
           ORDER BY verified_solved DESC, ${PUBLIC_STREAK_SQL} DESC, verified_longest_streak DESC, created_at ASC, id ASC
         ) AS position
         FROM users
         WHERE suspended_at IS NULL
         ORDER BY position LIMIT ${Math.trunc(limit)}
       ) top JOIN users u ON u.id = top.id
       ORDER BY top.position`,
    )
    .all({ now })
  return json(200, { total, players: rows.map((row) => toPublicProfile(row, now)) }, PUBLIC_HEADERS)
}

export function leaderboardRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/leaderboards/:date/:difficulty', (ctx) => getBoard(deps, ctx)),
    publicRoute('GET', '/v1/public/leaderboards/:date/:difficulty', (ctx) => getPublicBoard(deps, ctx)),
    publicRoute('GET', '/v1/public/players', (ctx) => getPublicPlayers(deps, ctx)),
  ]
}
