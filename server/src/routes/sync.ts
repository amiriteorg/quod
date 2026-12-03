/** GET /me/sync, PUT /me/games/:id, DELETE /me/games/:id, POST /me/records */

import type { Deps } from '../deps.ts'
import { empty, HttpError, json, readObject } from '../http.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import {
  addRecords,
  changesSince,
  deleteGame,
  gameStateText,
  isPuzzleId,
  MAX_GAMES_PER_USER,
  MAX_RECORDS_PER_BATCH,
  MAX_RECORDS_PER_USER,
  parseRecord,
  pruneTombstones,
  putGame,
  type ParsedRecord,
} from '../sync.ts'
import { isIntegerIn } from '../validation.ts'
import { viewerRow } from './common.ts'

const HOUR_MS = 3_600_000
const CURSOR = /^\d{1,16}$/

function parseSince(url: URL): number | null {
  const raw = url.searchParams.get('since')
  if (raw === null) return null
  if (!CURSOR.test(raw)) throw new HttpError('bad_request', 'since must be a cursor from an earlier sync.')
  return Number(raw)
}

function pathPuzzleId(ctx: UserCtx): string {
  const id = ctx.params.id
  if (!isPuzzleId(id)) throw new HttpError('bad_request', 'That is not a puzzle id.')
  return id
}

/** The stamp of the copy a write was based on: a stamp from an earlier answer, or null (or absent) for none. */
function parseBase(input: unknown): number | null {
  if (input === undefined || input === null) return null
  if (!isIntegerIn(input, 0, Number.MAX_SAFE_INTEGER)) throw new HttpError('bad_request', 'base must be the updatedAt of the copy this one is based on, or null.')
  return input
}

async function putGameRoute(deps: Deps, ctx: UserCtx): Promise<Response> {
  const id = pathPuzzleId(ctx)
  const body = await readObject(ctx.req)
  const state = gameStateText(body.state, id)
  if (state === null) {
    throw new HttpError('bad_request', 'A game needs its puzzle id, and 81 givens, values and notes in range.')
  }
  const base = parseBase(body.base)
  // 401, not a foreign-key error, if the account was deleted while the body was read.
  const user = viewerRow(deps, ctx).id
  const result = putGame(deps.db, user, id, state, base, deps.now())
  if (!result.ok && result.reason === 'conflict') throw new HttpError('conflict')
  if (!result.ok) {
    throw new HttpError('bad_request', `Sync keeps ${MAX_GAMES_PER_USER} puzzles in progress at most. Finish or clear one first.`)
  }
  return json(200, { id, updatedAt: result.stamp })
}

function deleteGameRoute(deps: Deps, ctx: UserCtx): Response {
  const id = pathPuzzleId(ctx)
  return json(200, { id, updatedAt: deleteGame(deps.db, ctx.session.userId, id, deps.now()) })
}

async function postRecords(deps: Deps, ctx: UserCtx): Promise<Response> {
  const body = await readObject(ctx.req)
  const list = body.records
  if (!Array.isArray(list) || list.length === 0 || list.length > MAX_RECORDS_PER_BATCH) {
    throw new HttpError('bad_request', `Send 1 to ${MAX_RECORDS_PER_BATCH} records.`)
  }
  const records: ParsedRecord[] = []
  for (const item of list) {
    const record = parseRecord(item)
    if (!record) throw new HttpError('bad_request', 'A record needs a puzzle id, its time, counts, day, finish time and look.')
    records.push(record)
  }
  const user = viewerRow(deps, ctx).id
  if (!addRecords(deps.db, user, records, deps.now())) {
    throw new HttpError('bad_request', `Sync keeps ${MAX_RECORDS_PER_USER} solves at most.`)
  }
  return empty(204)
}

export function syncRoutes(deps: Deps): Route[] {
  let lastPrune = Number.NEGATIVE_INFINITY

  /** Tombstones go at most once an hour, before a read, so the read sees the new horizon. */
  function pruneNow(): void {
    const at = deps.now()
    if (at - lastPrune < HOUR_MS) return
    lastPrune = at
    pruneTombstones(deps.db, at)
  }

  return [
    userRoute('GET', '/v1/me/sync', (ctx) => {
      const since = parseSince(ctx.url)
      pruneNow()
      return json(200, changesSince(deps.db, ctx.session.userId, since))
    }),
    userRoute('PUT', '/v1/me/games/:id', (ctx) => putGameRoute(deps, ctx)),
    userRoute('DELETE', '/v1/me/games/:id', (ctx) => deleteGameRoute(deps, ctx)),
    userRoute('POST', '/v1/me/records', (ctx) => postRecords(deps, ctx)),
  ]
}
