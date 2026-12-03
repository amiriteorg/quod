/** Bearer sessions. The raw token is returned once; only its SHA-256 is stored. */

import type { Database } from 'bun:sqlite'
import { createHash, randomBytes } from 'node:crypto'

const HOUR_MS = 3_600_000
export const SESSION_TTL_MS = 180 * 24 * HOUR_MS
/** Sliding expiry is written at most this often per session, not on every request. */
export const REFRESH_INTERVAL_MS = HOUR_MS

const TOKEN_FORMAT = /^[A-Za-z0-9_-]{43}$/
const BEARER = /^Bearer[ \t]+(\S+)[ \t]*$/i

export type Session = { userId: number; tokenHash: string }

export type Sessions = {
  create(userId: number): string
  authenticate(authorization: string | null): Session | null
  revoke(tokenHash: string): void
  revokeOthers(userId: number, keepTokenHash: string): void
}

export function hashToken(token: string): string {
  return createHash('sha256').update(token).digest('hex')
}

function newToken(): string {
  return randomBytes(32).toString('base64url')
}

type SessionRow = { user_id: number; refreshed_at: number; expires_at: number; suspended_at: number | null }

export function createSessions(db: Database, now: () => number): Sessions {
  const insert = db.query(
    'INSERT INTO sessions (token_hash, user_id, created_at, refreshed_at, expires_at) VALUES ($hash, $user, $now, $now, $expires)',
  )
  const find = db.query<SessionRow, [string]>(
    `SELECT s.user_id, s.refreshed_at, s.expires_at, u.suspended_at
     FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ?`,
  )
  const refresh = db.query('UPDATE sessions SET refreshed_at = $now, expires_at = $expires WHERE token_hash = $hash')
  const remove = db.query('DELETE FROM sessions WHERE token_hash = ?')
  const removeOthers = db.query('DELETE FROM sessions WHERE user_id = ? AND token_hash != ?')
  const purge = db.query('DELETE FROM sessions WHERE expires_at <= ?')
  let lastPurge = Number.NEGATIVE_INFINITY

  function purgeExpired(at: number): void {
    if (at - lastPurge < HOUR_MS) return
    lastPurge = at
    purge.run(at)
  }

  function authenticate(authorization: string | null): Session | null {
    const token = BEARER.exec(authorization ?? '')?.[1]
    if (!token || !TOKEN_FORMAT.test(token)) return null
    const at = now()
    purgeExpired(at)
    // Lookup by an unguessable SHA-256 digest: index timing reveals nothing about valid tokens.
    const tokenHash = hashToken(token)
    const row = find.get(tokenHash)
    if (!row) return null
    // Suspending deletes the account's sessions; one created in a race with it ends here.
    if (row.expires_at <= at || row.suspended_at !== null) {
      remove.run(tokenHash)
      return null
    }
    if (at - row.refreshed_at >= REFRESH_INTERVAL_MS) {
      refresh.run({ now: at, expires: at + SESSION_TTL_MS, hash: tokenHash })
    }
    return { userId: row.user_id, tokenHash }
  }

  return {
    create(userId) {
      const token = newToken()
      const at = now()
      insert.run({ hash: hashToken(token), user: userId, now: at, expires: at + SESSION_TTL_MS })
      return token
    },
    authenticate,
    revoke(tokenHash) {
      remove.run(tokenHash)
    },
    revokeOthers(userId, keepTokenHash) {
      removeOthers.run(userId, keepTokenHash)
    },
  }
}
