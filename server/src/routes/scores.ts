/** POST /scores: verify a daily solve against the regenerated puzzle and keep the best. */

import { boardEntryFor, boardTotal, type BoardQuery } from '../boards.ts'
import { dayNumber, utcDayNumber } from '../dates.ts'
import type { Deps } from '../deps.ts'
import type { Difficulty } from '../engine/grader.ts'
import { HttpError, json, readObject } from '../http.ts'
import { dailyPuzzle, FIRST_DAILY, solves } from '../puzzles.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { reconcileUserStats } from '../stats.ts'
import { isDifficulty, isIntegerIn } from '../validation.ts'

const MIN_SECONDS = 10
const MAX_SECONDS = 86_400
const MAX_COUNT = 1_000_000

type Submission = {
  date: string
  day: number
  difficulty: Difficulty
  seconds: number
  mistakes: number
  hints: number
  grid: string
  solvedOn: string
}

function parseSubmission(body: Record<string, unknown>): Submission {
  const { date, difficulty, seconds, mistakes, hints, grid, solvedOn } = body
  const day = dayNumber(date)
  const valid =
    typeof date === 'string' &&
    day !== null &&
    isDifficulty(difficulty) &&
    typeof seconds === 'number' &&
    Number.isInteger(seconds) &&
    isIntegerIn(mistakes, 0, MAX_COUNT) &&
    isIntegerIn(hints, 0, MAX_COUNT) &&
    typeof grid === 'string' &&
    typeof solvedOn === 'string' &&
    dayNumber(solvedOn) !== null
  if (!valid) {
    throw new HttpError('bad_request', 'A score needs date, difficulty, seconds, mistakes, hints, grid and solvedOn.')
  }
  return { date, day, difficulty, seconds, mistakes, hints, grid, solvedOn }
}

/** Throws the first rule the submission breaks; returns whether it is ranked. */
function judge(submission: Submission, today: number): boolean {
  if (submission.day > today + 1) throw new HttpError('future_date')
  if (submission.date < FIRST_DAILY) throw new HttpError('bad_request', `Dailies start on ${FIRST_DAILY}.`)
  if (submission.seconds < MIN_SECONDS || submission.seconds > MAX_SECONDS) throw new HttpError('implausible_time')
  if (!solves(submission.grid, dailyPuzzle(submission.date, submission.difficulty))) {
    throw new HttpError('invalid_solution')
  }
  return submission.hints === 0 && submission.solvedOn === submission.date && Math.abs(submission.day - today) <= 1
}

/** Keep the row only if it beats the stored one (fewer seconds, then fewer mistakes). */
function keepBest(deps: Deps, userId: number, submission: Submission, ranked: boolean): number {
  const key = { user: userId, date: submission.date, difficulty: submission.difficulty, ranked: ranked ? 1 : 0 }
  deps.db
    .query(
      `INSERT INTO scores (user_id, date, difficulty, ranked, seconds, mistakes, hints, solved_on, submitted_at)
       VALUES ($user, $date, $difficulty, $ranked, $seconds, $mistakes, $hints, $solvedOn, $at)
       ON CONFLICT (user_id, date, difficulty, ranked) DO UPDATE SET
         seconds = excluded.seconds, mistakes = excluded.mistakes, hints = excluded.hints,
         solved_on = excluded.solved_on, submitted_at = excluded.submitted_at
       WHERE excluded.seconds < scores.seconds
          OR (excluded.seconds = scores.seconds AND excluded.mistakes < scores.mistakes)`,
    )
    .run({
      ...key,
      seconds: submission.seconds,
      mistakes: submission.mistakes,
      hints: submission.hints,
      solvedOn: submission.solvedOn,
      at: deps.now(),
    })
  const row = deps.db
    .query<{ seconds: number }, typeof key>(
      'SELECT seconds FROM scores WHERE user_id = $user AND date = $date AND difficulty = $difficulty AND ranked = $ranked',
    )
    .get(key)
  if (!row) throw new Error('score row missing after upsert')
  return row.seconds
}

async function submit(deps: Deps, ctx: UserCtx): Promise<Response> {
  const submission = parseSubmission(await readObject(ctx.req))
  const now = deps.now()
  const ranked = judge(submission, utcDayNumber(now))
  const viewer = ctx.session.userId
  const best = keepBest(deps, viewer, submission, ranked)
  reconcileUserStats(deps.db, viewer, now, { stampNow: true })
  if (!ranked) return json(201, { ranked, rank: null, total: null, best })
  const board: BoardQuery = { viewer, date: submission.date, difficulty: submission.difficulty, scope: 'global' }
  return json(201, {
    ranked,
    rank: boardEntryFor(deps.db, board)?.rank ?? null,
    total: boardTotal(deps.db, board),
    best,
  })
}

export function scoreRoutes(deps: Deps): Route[] {
  return [userRoute('POST', '/v1/scores', (ctx) => submit(deps, ctx))]
}
