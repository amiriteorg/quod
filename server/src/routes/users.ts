/** GET /users/:username, GET /users?q= */

import type { Deps } from '../deps.ts'
import { HttpError, json } from '../http.ts'
import { notBlockedSql, relationOf, toProfile, USER_COLUMNS, type UserRow } from '../profiles.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { pathUsername, visibleUser } from './common.ts'

const SEARCH_LIMIT = 20
const SEARCHABLE = /^[a-z0-9_.]{1,20}$/

function getUser(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = visibleUser(deps, viewer, pathUsername(ctx))
  return json(200, { profile: toProfile(target), relation: relationOf(deps.db, viewer, target.id) })
}

function search(deps: Deps, ctx: UserCtx): Response {
  const q = ctx.url.searchParams.get('q')
  if (q === null) throw new HttpError('bad_request', 'Add ?q= to search.')
  const prefix = q.trim().toLowerCase()
  if (!SEARCHABLE.test(prefix)) return json(200, { users: [] })
  // Usernames only use . 0-9 _ a-z, all below "{", so [prefix, prefix + "{") is the prefix range.
  const rows = deps.db
    .query<UserRow, { prefix: string; upper: string; viewer: number }>(
      `SELECT ${USER_COLUMNS} FROM users u
       WHERE u.username >= $prefix AND u.username < $upper AND ${notBlockedSql('u.id')}
       ORDER BY u.username LIMIT ${SEARCH_LIMIT}`,
    )
    .all({ prefix, upper: `${prefix}{`, viewer: ctx.session.userId })
  return json(200, { users: rows.map(toProfile) })
}

export function userRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/users', (ctx) => search(deps, ctx)),
    userRoute('GET', '/v1/users/:username', (ctx) => getUser(deps, ctx)),
  ]
}
