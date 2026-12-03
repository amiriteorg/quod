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
  MAX_RECORDS_PER_BATCH,
  parseRecord,
  pruneTombstones,
  putGame,
  type ParsedRecord,
} from '../sync.ts'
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

async function putGameRoute(deps: Deps, ctx: UserCtx): Promise<Response> {
  const id = pathPuzzleId(ctx)
  const body = await readObject(ctx.req)
  const state = gameStateText(body.state, id)
  if (state === null) {
    throw new HttpError('bad_request', 'A game needs its puzzle id, and 81 givens, values and notes in range.')
  }
  // 401, not a foreign-key error, if the account was deleted while the body was read.
  const user = viewerRow(deps, ctx).id
  return json(200, { id, updatedAt: putGame(deps.db, user, id, state, deps.now()) })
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
  addRecords(deps.db, user, records, deps.now())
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
