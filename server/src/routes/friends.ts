/** GET /friends, POST /friends/:username, DELETE /friends/:username */

import type { Database } from 'bun:sqlite'
import type { Deps } from '../deps.ts'
import { empty, HttpError, json } from '../http.ts'
import { areFriends, hasBlocked, hasRequested, toProfile, USER_COLUMNS, type UserRow } from '../profiles.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { notSelf, pathUsername, visibleUser } from './common.ts'

function profilesVia(db: Database, sql: string, viewer: number, now: number) {
  return db.query<UserRow, [number]>(sql).all(viewer).map((row) => toProfile(row, now))
}

/** Suspended players are left out; their friendships and requests come back if they are unsuspended. */
function listFriends(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const now = deps.now()
  const select = `SELECT ${USER_COLUMNS} FROM`
  const active = 'AND u.suspended_at IS NULL ORDER BY u.username'
  return json(200, {
    friends: profilesVia(deps.db, `${select} friendships f JOIN users u ON u.id = f.friend_id WHERE f.user_id = ? ${active}`, viewer, now),
    incoming: profilesVia(deps.db, `${select} friend_requests r JOIN users u ON u.id = r.from_id WHERE r.to_id = ? ${active}`, viewer, now),
    outgoing: profilesVia(deps.db, `${select} friend_requests r JOIN users u ON u.id = r.to_id WHERE r.from_id = ? ${active}`, viewer, now),
  })
}

/** Remove any friendship or pending request between two players, in both directions. */
export function severTies(db: Database, a: number, b: number): void {
  db.query('DELETE FROM friendships WHERE (user_id = $a AND friend_id = $b) OR (user_id = $b AND friend_id = $a)').run({ a, b })
  db.query('DELETE FROM friend_requests WHERE (from_id = $a AND to_id = $b) OR (from_id = $b AND to_id = $a)').run({ a, b })
}

function befriend(deps: Deps, a: number, b: number): void {
  const at = deps.now()
  deps.db.transaction(() => {
    severTies(deps.db, a, b)
    const insert = deps.db.query('INSERT INTO friendships (user_id, friend_id, created_at) VALUES (?, ?, ?)')
    insert.run(a, b, at)
    insert.run(b, a, at)
  })()
}

function addFriend(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = visibleUser(deps, viewer, pathUsername(ctx))
  notSelf(viewer, target)
  if (hasBlocked(deps.db, viewer, target.id)) throw new HttpError('not_found')
  if (areFriends(deps.db, viewer, target.id)) return json(201, { relation: 'friends' })
  if (hasRequested(deps.db, target.id, viewer)) {
    befriend(deps, viewer, target.id)
    return json(201, { relation: 'friends' })
  }
  deps.db
    .query('INSERT OR IGNORE INTO friend_requests (from_id, to_id, created_at) VALUES (?, ?, ?)')
    .run(viewer, target.id, deps.now())
  return json(201, { relation: 'outgoing' })
}

function removeFriend(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = visibleUser(deps, viewer, pathUsername(ctx))
  notSelf(viewer, target)
  deps.db.transaction(() => severTies(deps.db, viewer, target.id))()
  return empty(204)
}

export function friendRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/friends', (ctx) => listFriends(deps, ctx)),
    userRoute('POST', '/v1/friends/:username', (ctx) => addFriend(deps, ctx)),
    userRoute('DELETE', '/v1/friends/:username', (ctx) => removeFriend(deps, ctx)),
  ]
}
