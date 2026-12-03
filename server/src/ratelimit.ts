/** In-memory sliding-window limits (single process). State resets on restart. */

export type Verdict = { ok: true } | { ok: false; retryAfter: number }

export type Limiter = {
  /** Count one event for `key` if it is under the limit. */
  hit(key: string): Verdict
  /** Whether `key` is under the limit, without counting anything. */
  check(key: string): Verdict
  record(key: string): void
  reset(key: string): void
}

export type LimiterOptions = { limit: number; windowMs: number; now: () => number }

export function createLimiter({ limit, windowMs, now }: LimiterOptions): Limiter {
  const events = new Map<string, number[]>()
  let lastSweep = now()

  function sweep(at: number): void {
    if (at - lastSweep < windowMs) return
    lastSweep = at
    for (const [key, times] of events) {
      if ((times[times.length - 1] ?? 0) <= at - windowMs) events.delete(key)
    }
  }

  function recent(key: string, at: number): number[] {
    sweep(at)
    const times = events.get(key)
    if (!times) return []
    const cutoff = at - windowMs
    let drop = 0
    while (drop < times.length && (times[drop] ?? 0) <= cutoff) drop++
    if (drop) times.splice(0, drop)
    if (!times.length) events.delete(key)
    return times
  }

  function verdict(times: number[], at: number): Verdict {
    if (times.length < limit) return { ok: true }
    const oldest = times[0] ?? at
    return { ok: false, retryAfter: Math.max(1, Math.ceil((oldest + windowMs - at) / 1000)) }
  }

  function record(key: string): void {
    const at = now()
    const times = recent(key, at)
    if (times.length) times.push(at)
    else events.set(key, [at])
  }

  return {
    check: (key) => {
      const at = now()
      return verdict(recent(key, at), at)
    },
    hit: (key) => {
      const at = now()
      const result = verdict(recent(key, at), at)
      if (result.ok) record(key)
      return result
    },
    record,
    reset: (key) => {
      events.delete(key)
    },
  }
}

export type Limits = {
  authByIp: Limiter
  /** Password attempts per username and client address: an outsider's guesses lock only them out. */
  loginsByUsernameAndIp: Limiter
  /** A looser ceiling per username across every address, against guessing from many addresses. */
  loginsByUsername: Limiter
  /** Current-password checks (password change, account deletion) per username and session. */
  passwordChecksBySession: Limiter
  writesByUser: Limiter
}

const MINUTE = 60_000

/** The limits from docs/API.md "Conventions". */
export function createLimits(now: () => number): Limits {
  return {
    authByIp: createLimiter({ limit: 10, windowMs: MINUTE, now }),
    loginsByUsernameAndIp: createLimiter({ limit: 5, windowMs: 15 * MINUTE, now }),
    loginsByUsername: createLimiter({ limit: 50, windowMs: 60 * MINUTE, now }),
    passwordChecksBySession: createLimiter({ limit: 5, windowMs: 15 * MINUTE, now }),
    writesByUser: createLimiter({ limit: 60, windowMs: MINUTE, now }),
  }
}

export type ServerLike = { requestIP(req: Request): { address: string } | null }

/**
 * The caller's address. X-Forwarded-For is honoured only when the deployment says a trusted
 * proxy (Traefik) sets it; then its first entry is the client.
 */
export function clientIp(req: Request, server: ServerLike | undefined, trustProxy: boolean): string {
  if (trustProxy) {
    const first = req.headers.get('x-forwarded-for')?.split(',')[0]?.trim()
    if (first) return first
  }
  return server?.requestIP(req)?.address ?? 'unknown'
}
