/** GET /leaderboards/:date/:difficulty?scope=global|friends&limit=50 */

import { boardEntries, boardEntryFor, boardTotal, type BoardQuery, type Scope } from '../boards.ts'
import { isDate } from '../dates.ts'
import type { Deps } from '../deps.ts'
import { HttpError, json } from '../http.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { isDifficulty } from '../validation.ts'

const DEFAULT_LIMIT = 50
const MAX_LIMIT = 100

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

export function leaderboardRoutes(deps: Deps): Route[] {
  return [userRoute('GET', '/v1/leaderboards/:date/:difficulty', (ctx) => getBoard(deps, ctx))]
}
