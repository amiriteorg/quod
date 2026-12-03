/** POST/DELETE /blocks/:username, POST /reports */

import type { Deps } from '../deps.ts'
import { empty, HttpError, readObject } from '../http.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { lookupUsername, parseReportReason } from '../validation.ts'
import { existingUser, notSelf, pathUsername } from './common.ts'
import { severTies } from './friends.ts'

/** Blocking someone who already blocked you is allowed: it keeps them out if they unblock. */
function block(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = existingUser(deps, pathUsername(ctx))
  notSelf(viewer, target)
  deps.db.transaction(() => {
    deps.db
      .query('INSERT OR IGNORE INTO blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, ?)')
      .run(viewer, target.id, deps.now())
    severTies(deps.db, viewer, target.id)
  })()
  return empty(204)
}

function unblock(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = existingUser(deps, pathUsername(ctx))
  notSelf(viewer, target)
  deps.db.query('DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?').run(viewer, target.id)
  return empty(204)
}

async function report(deps: Deps, ctx: UserCtx): Promise<Response> {
  const body = await readObject(ctx.req)
  if (typeof body.username !== 'string') throw new HttpError('bad_request', 'Send the username to report.')
  const reason = parseReportReason(body.reason)
  if (!reason) throw new HttpError('bad_request', 'A reason is 1 to 500 characters.')
  const name = lookupUsername(body.username)
  if (!name) throw new HttpError('not_found')
  const viewer = ctx.session.userId
  const target = existingUser(deps, name)
  notSelf(viewer, target)
  deps.db
    .query(
      'INSERT INTO reports (reporter_id, reported_id, reported_username, reason, created_at) VALUES (?, ?, ?, ?, ?)',
    )
    .run(viewer, target.id, target.username, reason, deps.now())
  return empty(202)
}

export function safetyRoutes(deps: Deps): Route[] {
  return [
    userRoute('POST', '/v1/blocks/:username', (ctx) => block(deps, ctx)),
    userRoute('DELETE', '/v1/blocks/:username', (ctx) => unblock(deps, ctx)),
    userRoute('POST', '/v1/reports', (ctx) => report(deps, ctx)),
  ]
}
