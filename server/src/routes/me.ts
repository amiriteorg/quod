/** GET /me, PATCH /me/profile, PUT /me/avatar, DELETE /me/avatar, PUT /me/stats, DELETE /me */

import { randomBytes } from 'node:crypto'
import type { Deps } from '../deps.ts'
import { empty, HttpError, json, MAX_AVATAR_BYTES, readBinary, readObject } from '../http.ts'
import { eraseAccount, eraseAvatar, noteAvatarReplaced } from '../erasures.ts'
import { toProfile } from '../profiles.ts'
import { userRoute, type Route, type UserCtx } from '../router.ts'
import { reconcileUserStats } from '../stats.ts'
import { avatarImage } from '../images.ts'
import { parseProfilePatch, parseStats } from '../validation.ts'
import { accountOf, confirmPassword, viewerRow } from './common.ts'

function getMe(deps: Deps, ctx: UserCtx): Response {
  const row = viewerRow(deps, ctx)
  const blocked = deps.db
    .query<{ username: string }, [number]>(
      `SELECT u.username FROM blocks k JOIN users u ON u.id = k.blocked_id
       WHERE k.blocker_id = ? AND u.suspended_at IS NULL ORDER BY u.username`,
    )
    .all(row.id)
    .map((entry) => entry.username)
  const incomingRequests =
    deps.db
      .query<{ count: number }, [number]>(
        'SELECT COUNT(*) AS count FROM friend_requests r JOIN users u ON u.id = r.from_id WHERE r.to_id = ? AND u.suspended_at IS NULL',
      )
      .get(row.id)?.count ?? 0
  return json(200, { profile: toProfile(row, deps.now()), blocked, incomingRequests })
}

async function patchProfile(deps: Deps, ctx: UserCtx): Promise<Response> {
  const patch = parseProfilePatch(await readObject(ctx.req))
  if (!patch) throw new HttpError('invalid_profile')
  const now = deps.now()
  const current = toProfile(viewerRow(deps, ctx), now)
  const avatar = patch.avatar ?? current.avatar
  const frame = patch.avatar?.frame ?? current.avatar.frame ?? 'none'
  deps.db
    .query(
      `UPDATE users SET avatar_sticker = $sticker, avatar_color = $color, avatar_frame = $frame,
                        title = $title, showcase = $showcase, tint = $tint, banner = $banner, bio = $bio
       WHERE id = $id`,
    )
    .run({
      sticker: avatar.sticker,
      color: avatar.color,
      frame,
      title: patch.title === undefined ? current.title : patch.title,
      showcase: JSON.stringify(patch.showcase ?? current.showcase),
      tint: patch.tint ?? current.tint,
      banner: patch.banner ?? current.banner,
      bio: patch.bio === undefined ? current.bio : patch.bio,
      id: ctx.session.userId,
    })
  return json(200, { profile: toProfile(viewerRow(deps, ctx), now) })
}

async function putAvatar(deps: Deps, ctx: UserCtx): Promise<Response> {
  const bytes = await readBinary(ctx.req, MAX_AVATAR_BYTES)
  const image = avatarImage(bytes)
  if (!image) throw new HttpError('invalid_image')
  const { type } = image
  const version = randomBytes(6).toString('base64url')
  // 401, not a foreign-key error, if the account was deleted while the upload was read.
  const user = viewerRow(deps, ctx).id
  deps.db.transaction(() => {
    // The image this one replaces is erased: a restored backup must not bring it back.
    noteAvatarReplaced(deps.db, user, deps.now())
    deps.db
      .query(
        `INSERT INTO avatars (user_id, type, image) VALUES (?, ?, ?)
         ON CONFLICT (user_id) DO UPDATE SET type = excluded.type, image = excluded.image`,
      )
      .run(user, type, bytes)
    deps.db.query('UPDATE users SET avatar_version = ? WHERE id = ?').run(version, user)
  })()
  deps.saveErasures()
  return json(200, { profile: toProfile(viewerRow(deps, ctx), deps.now()) })
}

function deleteAvatar(deps: Deps, ctx: UserCtx): Response {
  if (eraseAvatar(deps.db, ctx.session.userId, deps.now()) !== null) deps.saveErasures()
  return json(200, { profile: toProfile(viewerRow(deps, ctx), deps.now()) })
}

async function putStats(deps: Deps, ctx: UserCtx): Promise<Response> {
  const stats = parseStats(await readObject(ctx.req))
  if (!stats) throw new HttpError('bad_request', 'Stats need solved, streak, longestStreak, best, trophies and stickers.')
  if (stats.streak > stats.longestStreak) throw new HttpError('bad_request', 'streak cannot be longer than longestStreak.')
  // Impossible values are clamped (see clampReported); they never rank anyone publicly.
  reconcileUserStats(deps.db, ctx.session.userId, deps.now(), { incoming: stats })
  return empty(204)
}

async function deleteMe(deps: Deps, ctx: UserCtx): Promise<Response> {
  const body = await readObject(ctx.req)
  if (typeof body.password !== 'string') throw new HttpError('bad_request', 'Send your password to delete the account.')
  const account = accountOf(deps, ctx.session.userId)
  await confirmPassword(deps, ctx.session, account, body.password)
  // ON DELETE CASCADE removes the avatar, sessions, scores, friendships, requests, blocks, filed
  // reports, and the synced games and solve records; the erasure note keeps a restore from undoing it.
  eraseAccount(deps.db, ctx.session.userId, deps.now())
  deps.saveErasures()
  deps.limits.loginsByUsername.reset(account.username)
  return empty(204)
}

export function meRoutes(deps: Deps): Route[] {
  return [
    userRoute('GET', '/v1/me', (ctx) => getMe(deps, ctx)),
    userRoute('PATCH', '/v1/me/profile', (ctx) => patchProfile(deps, ctx)),
    userRoute('PUT', '/v1/me/avatar', (ctx) => putAvatar(deps, ctx), { maxBodyBytes: MAX_AVATAR_BYTES }),
    userRoute('DELETE', '/v1/me/avatar', (ctx) => deleteAvatar(deps, ctx)),
    userRoute('PUT', '/v1/me/stats', (ctx) => putStats(deps, ctx)),
    userRoute('DELETE', '/v1/me', (ctx) => deleteMe(deps, ctx)),
  ]
}
