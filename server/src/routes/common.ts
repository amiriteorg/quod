/** Helpers shared by route modules. */

import { ensureUnder, spend, type Deps } from '../deps.ts'
import { HttpError } from '../http.ts'
import { findActiveUserByName, findUserById, hasBlocked, type UserRow } from '../profiles.ts'
import type { UserCtx } from '../router.ts'
import type { Session } from '../sessions.ts'
import { lookupUsername } from '../validation.ts'

/** The signed-in player's row. A session outliving its user (deleted mid-request) is unauthorized. */
export function viewerRow(deps: Deps, ctx: UserCtx): UserRow {
  const row = findUserById(deps.db, ctx.session.userId)
  if (!row) throw new HttpError('unauthorized')
  return row
}

/** The `:username` path parameter, lowercased. A name that cannot exist is simply not found. */
export function pathUsername(ctx: UserCtx): string {
  const name = lookupUsername(ctx.params.username)
  if (!name) throw new HttpError('not_found')
  return name
}

/** A player other players can address. A suspended one is not found, like a missing one. */
export function existingUser(deps: Deps, username: string): UserRow {
  const row = findActiveUserByName(deps.db, username)
  if (!row) throw new HttpError('not_found')
  return row
}

/** A user the viewer may see: 404 when missing or when they blocked the viewer. */
export function visibleUser(deps: Deps, viewer: number, username: string): UserRow {
  const row = existingUser(deps, username)
  if (row.id !== viewer && hasBlocked(deps.db, row.id, viewer)) throw new HttpError('not_found')
  return row
}

export function notSelf(viewer: number, target: UserRow): void {
  if (target.id === viewer) throw new HttpError('self')
}

type Account = { username: string; password_hash: string }

export function accountOf(deps: Deps, userId: number): Account {
  const row = deps.db
    .query<Account, [number]>('SELECT username, password_hash FROM users WHERE id = ?')
    .get(userId)
  if (!row) throw new HttpError('unauthorized')
  return row
}

/**
 * Re-check the password of a signed-in account. Attempts count per username and session, so a
 * stolen token cannot be used to guess the password, while failed logins by anyone else never
 * stop the owner changing the password or deleting the account from a signed-in device. The
 * attempt is counted right before argon2 starts (see `login`), so a parallel burst cannot outrun it.
 */
export async function confirmPassword(deps: Deps, session: Session, account: Account, password: string): Promise<void> {
  const limiter = deps.limits.passwordChecksBySession
  const key = `${account.username}|${session.tokenHash}`
  ensureUnder(limiter, key)
  const ok = await deps.passwords.verify(password, account.password_hash, () => spend(limiter, key))
  if (!ok) throw new HttpError('invalid_credentials')
  limiter.reset(key)
}
