/** GET /me, PATCH /me/profile, PUT /me/stats, DELETE /me */

import type { Deps } from '../deps.ts'
import { empty, HttpError, json, readObject } from '../http.ts'
import { toProfile } from '../profiles.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { parseProfilePatch, parseStats } from '../validation.ts'
import { accountOf, confirmPassword, viewerRow } from './common.ts'

function getMe(deps: Deps, ctx: UserCtx): Response {
  const row = viewerRow(deps, ctx)
  const blocked = deps.db
    .query<{ username: string }, [number]>(
      'SELECT u.username FROM blocks k JOIN users u ON u.id = k.blocked_id WHERE k.blocker_id = ? ORDER BY u.username',
    )
    .all(row.id)
    .map((entry) => entry.username)
  return json(200, { profile: toProfile(row), blocked })
}

async function patchProfile(deps: Deps, ctx: UserCtx): Promise<Response> {
  const patch = parseProfilePatch(await readObject(ctx.req))
  if (!patch) throw new HttpError('invalid_profile')
  const current = toProfile(viewerRow(deps, ctx))
  const avatar = patch.avatar ?? current.avatar
  deps.db
    .query(
      `UPDATE users SET avatar_sticker = $sticker, avatar_color = $color, title = $title, showcase = $showcase, tint = $tint
       WHERE id = $id`,
    )
    .run({
      sticker: avatar.sticker,
      color: avatar.color,
      title: patch.title === undefined ? current.title : patch.title,
      showcase: JSON.stringify(patch.showcase ?? current.showcase),
      tint: patch.tint ?? current.tint,
      id: ctx.session.userId,
    })
  return json(200, { profile: toProfile(viewerRow(deps, ctx)) })
}

async function putStats(deps: Deps, ctx: UserCtx): Promise<Response> {
  const stats = parseStats(await readObject(ctx.req))
  if (!stats) throw new HttpError('bad_request', 'Stats need solved, streak, longestStreak, best, trophies and stickers.')
  deps.db.query('UPDATE users SET stats = ? WHERE id = ?').run(JSON.stringify(stats), ctx.session.userId)
  return empty(204)
}

async function deleteMe(deps: Deps, ctx: UserCtx): Promise<Response> {
  const body = await readObject(ctx.req)
  if (typeof body.password !== 'string') throw new HttpError('bad_request', 'Send your password to delete the account.')
  const account = accountOf(deps, ctx.session.userId)
  await confirmPassword(deps, account, body.password)
  // ON DELETE CASCADE removes sessions, scores, friendships, requests, blocks and filed reports.
  deps.db.query('DELETE FROM users WHERE id = ?').run(ctx.session.userId)
  deps.limits.failedLoginsByUsername.reset(account.username)
  return empty(204)
}

export function meRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/me', (ctx) => getMe(deps, ctx)),
    userRoute('PATCH', '/v1/me/profile', (ctx) => patchProfile(deps, ctx)),
    userRoute('PUT', '/v1/me/stats', (ctx) => putStats(deps, ctx)),
    userRoute('DELETE', '/v1/me', (ctx) => deleteMe(deps, ctx)),
  ]
}
