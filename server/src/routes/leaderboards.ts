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
import { toProfile, USER_COLUMNS, type UserRow } from '../profiles.ts'
import { publicRoute, userRoute, type Ctx, type Route, type UserCtx } from '../router.ts'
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

function getPublicPlayers(deps: Deps, ctx: Ctx): Response {
  const limit = parseLimit(ctx.url.searchParams.get('limit'))
  const now = deps.now()
  const total = deps.db.query<{ total: number }, []>('SELECT COUNT(*) AS total FROM users').get()?.total ?? 0
  // Pick the top ids first, then read the full rows for those only.
  const rows = deps.db
    .query<UserRow, []>(
      `SELECT ${USER_COLUMNS} FROM (
         SELECT id, ROW_NUMBER() OVER (
           ORDER BY CAST(json_extract(stats, '$.solved') AS INTEGER) DESC,
                    CAST(json_extract(stats, '$.streak') AS INTEGER) DESC,
                    CAST(json_extract(stats, '$.longestStreak') AS INTEGER) DESC,
                    created_at ASC
         ) AS position
         FROM users
         ORDER BY position LIMIT ${Math.trunc(limit)}
       ) top JOIN users u ON u.id = top.id
       ORDER BY top.position`,
    )
    .all()
  const players = rows
    .map((row) => toProfile(row, now))
    .sort((a, b) =>
      b.stats.solved - a.stats.solved ||
      b.stats.streak - a.stats.streak ||
      b.stats.longestStreak - a.stats.longestStreak,
    )
  return json(
    200,
    {
      total,
      players,
    },
    PUBLIC_HEADERS,
  )
}

export function leaderboardRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/leaderboards/:date/:difficulty', (ctx) => getBoard(deps, ctx)),
    publicRoute('GET', '/v1/public/leaderboards/:date/:difficulty', (ctx) => getPublicBoard(deps, ctx)),
    publicRoute('GET', '/v1/public/players', (ctx) => getPublicPlayers(deps, ctx)),
  ]
}
