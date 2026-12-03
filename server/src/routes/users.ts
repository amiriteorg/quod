/** GET /users/:username, GET /users/:username/avatar, GET /users?q= */

import type { Deps } from '../deps.ts'
import { HttpError, json } from '../http.ts'
import { notBlockedSql, relationOf, toProfile, USER_COLUMNS, type UserRow } from '../profiles.ts'
import { publicRoute, userRoute, type Ctx, type Route, type UserCtx } from '../router.ts'
import { lookupUsername } from '../validation.ts'
import { pathUsername, visibleUser } from './common.ts'

const SEARCH_LIMIT = 20
const SEARCHABLE = /^[a-z0-9_.]{1,20}$/

function getUser(deps: Deps, ctx: UserCtx): Response {
  const viewer = ctx.session.userId
  const target = visibleUser(deps, viewer, pathUsername(ctx))
  return json(200, { profile: toProfile(target, deps.now()), relation: relationOf(deps.db, viewer, target.id) })
}

function getAvatar(deps: Deps, ctx: Ctx): Response {
  const username = lookupUsername(ctx.params.username)
  if (!username) throw new HttpError('not_found')
  const row = deps.db
    .query<{ image: Uint8Array; type: string; avatar_version: string | null }, [string]>(
      `SELECT a.image, a.type, u.avatar_version FROM users u JOIN avatars a ON a.user_id = u.id
       WHERE u.username = ? AND u.suspended_at IS NULL`,
    )
    .get(username)
  if (!row) throw new HttpError('not_found')
  const versioned = ctx.url.searchParams.get('v') === row.avatar_version && row.avatar_version !== null
  return new Response(row.image, {
    status: 200,
    headers: {
      'Content-Type': row.type,
      'Cache-Control': versioned ? 'public, max-age=31536000, immutable' : 'no-store',
      'Access-Control-Allow-Origin': '*',
      'X-Content-Type-Options': 'nosniff',
    },
  })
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
       WHERE u.username >= $prefix AND u.username < $upper AND u.suspended_at IS NULL AND ${notBlockedSql('u.id')}
       ORDER BY u.username LIMIT ${SEARCH_LIMIT}`,
    )
    .all({ prefix, upper: `${prefix}{`, viewer: ctx.session.userId })
  const now = deps.now()
  return json(200, { users: rows.map((row) => toProfile(row, now)) })
}

export function userRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/users', (ctx) => search(deps, ctx)),
    userRoute('GET', '/v1/users/:username', (ctx) => getUser(deps, ctx)),
    publicRoute('GET', '/v1/users/:username/avatar', (ctx) => getAvatar(deps, ctx)),
  ]
}
