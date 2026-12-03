/** Everything a route needs, built once per app so tests get isolated state. */

import type { Database } from 'bun:sqlite'
import { exportErasures } from './erasures.ts'
import { errorClass, HttpError } from './http.ts'
import { createPasswords, defaultGate, type GateOptions, type HashCost, type Passwords } from './passwords.ts'
import { createLimits, type Limiter, type Limits } from './ratelimit.ts'
import { createSessions, type Sessions } from './sessions.ts'

export type Deps = {
  db: Database
  now: () => number
  version: string
  sessions: Sessions
  passwords: Passwords
  limits: Limits
  /** Export the erasure notes after a change (src/erasures.ts); a failure is logged, not thrown. */
  saveErasures: () => void
}

export type DepsOptions = {
  db: Database
  now: () => number
  version: string
  passwordCost?: HashCost
  passwordGate?: GateOptions
  /** Where the erasure notes are exported; none in tests that do not ask. */
  erasuresPath?: string
}

export function createDeps({ db, now, version, passwordCost, passwordGate, erasuresPath }: DepsOptions): Deps {
  return {
    db,
    now,
    version,
    sessions: createSessions(db, now),
    passwords: createPasswords(passwordCost, passwordGate ?? defaultGate()),
    limits: createLimits(now),
    saveErasures: () => {
      if (!erasuresPath) return
      // The note is already committed; the nightly backup exports again if this write failed.
      try {
        exportErasures(db, erasuresPath)
      } catch (error) {
        console.error(`erasures export failed: ${errorClass(error)}`)
      }
    },
  }
}

export function rateLimited(retryAfter: number): HttpError {
  return new HttpError('rate_limited', undefined, { 'Retry-After': String(retryAfter) })
}

/** Count one event, or throw 429 with Retry-After. */
export function spend(limiter: Limiter, key: string): void {
  const verdict = limiter.hit(key)
  if (!verdict.ok) throw rateLimited(verdict.retryAfter)
}

/** Throw 429 if `key` is already over the limit, without counting. */
export function ensureUnder(limiter: Limiter, key: string): void {
  const verdict = limiter.check(key)
  if (!verdict.ok) throw rateLimited(verdict.retryAfter)
}

/** Count one event against every limiter, or against none when any of them is full (then 429). */
export function spendAll(...entries: ReadonlyArray<readonly [Limiter, string]>): void {
  for (const [limiter, key] of entries) ensureUnder(limiter, key)
  for (const [limiter, key] of entries) limiter.record(key)
}
