/** POST /auth/register, /auth/login, /auth/logout, /auth/password */

import { ensureUnder, spendAll, type Deps } from '../deps.ts'
import { utcDate } from '../dates.ts'
import { empty, HttpError, json, readObject } from '../http.ts'
import { DEFAULT_LOOK, findUserById, toProfile } from '../profiles.ts'
import { publicRoute, userRoute, type Ctx, type Route, type UserCtx } from '../router.ts'
import { canonicalUsername, isValidPassword, lookupUsername } from '../validation.ts'
import { accountOf, confirmPassword } from './common.ts'

function isUniqueViolation(error: unknown): boolean {
  return error instanceof Error && 'code' in error && error.code === 'SQLITE_CONSTRAINT_UNIQUE'
}

function insertUser(deps: Deps, username: string, passwordHash: string): number {
  const at = deps.now()
  try {
    const row = deps.db
      .query<{ id: number }, Record<string, string | number>>(
        `INSERT INTO users (username, password_hash, joined, created_at, avatar_sticker, avatar_color, title, showcase, tint, stats)
         VALUES ($username, $hash, $joined, $at, $sticker, $color, NULL, $showcase, $tint, $stats) RETURNING id`,
      )
      .get({
        username,
        hash: passwordHash,
        joined: utcDate(at),
        at,
        sticker: DEFAULT_LOOK.avatar.sticker,
        color: DEFAULT_LOOK.avatar.color,
        showcase: JSON.stringify(DEFAULT_LOOK.showcase),
        tint: DEFAULT_LOOK.tint,
        stats: JSON.stringify(DEFAULT_LOOK.stats),
      })
    if (!row) throw new Error('INSERT ... RETURNING returned no row')
    return row.id
  } catch (error) {
    if (isUniqueViolation(error)) throw new HttpError('username_taken')
    throw error
  }
}

function signedIn(deps: Deps, status: number, userId: number): Response {
  const token = deps.sessions.create(userId)
  const row = findUserById(deps.db, userId)
  if (!row) throw new Error('user vanished while signing in')
  return json(status, { token, profile: toProfile(row, deps.now()) })
}

async function register(deps: Deps, ctx: Ctx): Promise<Response> {
  const body = await readObject(ctx.req)
  const username = canonicalUsername(body.username)
  if (!username) throw new HttpError('invalid_username')
  if (!isValidPassword(body.password)) throw new HttpError('weak_password')
  const taken = deps.db.query('SELECT 1 FROM users WHERE username = ?').get(username)
  if (taken) throw new HttpError('username_taken')
  const id = insertUser(deps, username, await deps.passwords.hash(body.password))
  return signedIn(deps, 201, id)
}

async function login(deps: Deps, ctx: Ctx): Promise<Response> {
  const body = await readObject(ctx.req)
  if (typeof body.username !== 'string' || typeof body.password !== 'string') {
    throw new HttpError('bad_request', 'Send a username and a password.')
  }
  const username = lookupUsername(body.username)
  const lockKey = username ?? body.username.toLowerCase().slice(0, 64)
  const perAddress = `${lockKey}|${ctx.ip}`
  const { loginsByUsernameAndIp: failures, loginsByUsername: ceiling } = deps.limits
  // Refuse an already-locked caller before it takes a place in the argon2 queue.
  ensureUnder(failures, perAddress)
  ensureUnder(ceiling, lockKey)
  const account = username
    ? deps.db
        .query<{ id: number; password_hash: string; suspended_at: number | null }, [string]>(
          'SELECT id, password_hash, suspended_at FROM users WHERE username = ?',
        )
        .get(username)
    : null
  // The attempt is counted once a hashing slot is free, synchronously right before argon2: never
  // after the await, or a parallel burst would all pass the check before any failure was recorded;
  // and never for a caller refused because argon2 is busy. A success clears the per-address count;
  // the per-username ceiling keeps counting, so it bounds guesses from many addresses.
  const ok = await deps.passwords.verify(body.password, account?.password_hash ?? null, () =>
    spendAll([failures, perAddress], [ceiling, lockKey]),
  )
  if (!account || !ok) throw new HttpError('invalid_credentials')
  failures.reset(perAddress)
  // Only after the right password, so a guess never learns that an account is suspended.
  if (account.suspended_at !== null) throw new HttpError('suspended')
  return signedIn(deps, 200, account.id)
}

function logout(deps: Deps, ctx: UserCtx): Response {
  deps.sessions.revoke(ctx.session.tokenHash)
  return empty(204)
}

async function changePassword(deps: Deps, ctx: UserCtx): Promise<Response> {
  const body = await readObject(ctx.req)
  if (typeof body.currentPassword !== 'string') {
    throw new HttpError('bad_request', 'Send currentPassword and newPassword.')
  }
  if (!isValidPassword(body.newPassword)) throw new HttpError('weak_password')
  const account = accountOf(deps, ctx.session.userId)
  await confirmPassword(deps, ctx.session, account, body.currentPassword)
  const hash = await deps.passwords.hash(body.newPassword)
  deps.db.transaction(() => {
    deps.db.query('UPDATE users SET password_hash = ? WHERE id = ?').run(hash, ctx.session.userId)
    deps.sessions.revokeOthers(ctx.session.userId, ctx.session.tokenHash)
  })()
  return empty(204)
}

export function authRoutes(deps: Deps): Route[] {
  const limited = { authLimited: true }
  return [
    publicRoute('POST', '/v1/auth/register', (ctx) => register(deps, ctx), limited),
    publicRoute('POST', '/v1/auth/login', (ctx) => login(deps, ctx), limited),
    userRoute('POST', '/v1/auth/logout', (ctx) => logout(deps, ctx), limited),
    userRoute('POST', '/v1/auth/password', (ctx) => changePassword(deps, ctx), limited),
  ]
}
