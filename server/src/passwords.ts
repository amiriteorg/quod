/** argon2id via Bun.password. Passwords are never logged or stored in plain text. */

import { availableParallelism } from 'node:os'
import { HttpError } from './http.ts'

export type HashCost = { memoryCost: number; timeCost: number }

/** How many argon2 runs may hash at once, and how many more may wait for a turn. */
export type GateOptions = { concurrency: number; queue: number }

/** Run `task` in a free slot; `beforeHashing` runs synchronously once the slot is taken. */
export type Gate = <T>(task: () => Promise<T>, beforeHashing?: () => void) => Promise<T>

/** About half the cores (each run takes a core and 64 MiB for ~65 ms), and a short queue. */
export function defaultGate(concurrency?: number): GateOptions {
  return { concurrency: concurrency ?? Math.max(1, Math.floor(availableParallelism() / 2)), queue: 32 }
}

/** Seconds a refused caller is asked to wait: the queue drains in well under that. */
const BUSY_RETRY_AFTER = 1

/**
 * Caps concurrent argon2 work so a burst of logins cannot exhaust CPU and memory. A caller that
 * finds every slot busy and the queue full is refused at once with 429 rate_limited.
 */
export function createGate({ concurrency, queue }: GateOptions): Gate {
  let active = 0
  const waiting: Array<() => void> = []

  function release(): void {
    const next = waiting.shift()
    // Hand the slot straight to the next caller, so `active` stays the same.
    if (next) next()
    else active--
  }

  return async (task, beforeHashing) => {
    if (active < concurrency) {
      active++
    } else {
      if (waiting.length >= queue) {
        throw new HttpError('rate_limited', undefined, { 'Retry-After': String(BUSY_RETRY_AFTER) })
      }
      await new Promise<void>((resolve) => waiting.push(resolve))
    }
    try {
      beforeHashing?.()
      return await task()
    } finally {
      release()
    }
  }
}

export type Passwords = {
  /** Hash a new password. 429 rate_limited when argon2 is saturated. */
  hash(password: string): Promise<string>
  /**
   * Verify against `hash`, or against a dummy hash when the account does not exist, so a
   * missing username costs the same time as a wrong password. `beforeHashing` runs
   * synchronously once a slot is free, right before argon2 starts: count the attempt there, so
   * a refused (busy) attempt is never counted and a counted one always runs.
   */
  verify(password: string, hash: string | null, beforeHashing?: () => void): Promise<boolean>
}

/** `cost` lowers the work factor for tests; production uses Bun's argon2id defaults. */
export function createPasswords(cost?: HashCost, gate: GateOptions = defaultGate()): Passwords {
  const options = { algorithm: 'argon2id' as const, ...cost }
  const run = createGate(gate)
  // Computed once, outside the gate, so it never waits behind (or holds) a slot.
  let dummy: Promise<string> | null = null

  return {
    hash: (password) => run(() => Bun.password.hash(password, options)),
    async verify(password, stored, beforeHashing) {
      if (stored) return run(() => Bun.password.verify(password, stored), beforeHashing)
      dummy ??= Bun.password.hash('quod-dummy-password-for-timing', options)
      const dummyHash = await dummy
      await run(() => Bun.password.verify(password, dummyHash), beforeHashing)
      return false
    },
  }
}
