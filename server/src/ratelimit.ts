/** In-memory sliding-window limits (single process). State resets on restart. */

import { isIP } from 'node:net'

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
 * Where the client address comes from (`TRUST_PROXY`):
 *
 * - `none` (unset): the TCP peer. Right when clients connect directly, or for local development.
 * - `forwarded` (`1`): the first `X-Forwarded-For` entry. Only right when exactly one proxy sits
 *   in front and it *replaces* any `X-Forwarded-For` the client sent. It is wrong behind
 *   Cloudflare, which appends to the client's header: the first entry is then whatever the
 *   client chose (if the proxy passes the header on) or a Cloudflare edge address shared by
 *   everyone in that region (if the proxy rewrites it).
 * - `cloudflare`: `CF-Connecting-IP`, which Cloudflare overwrites on every request. Only safe when
 *   nothing but Cloudflare can reach the proxy (an IP allowlist of Cloudflare's ranges, a
 *   tunnel, or authenticated origin pulls); anyone connecting directly could set it otherwise.
 *
 * A header value that is not a single valid IP address is ignored in favour of the TCP peer.
 */
export type TrustProxy = 'none' | 'forwarded' | 'cloudflare'

/** Read `TRUST_PROXY`. An unknown value is a startup error rather than a silent fallback. */
export function parseTrustProxy(raw: string | undefined): TrustProxy {
  if (raw === undefined || raw === '' || raw === '0') return 'none'
  if (raw === '1') return 'forwarded'
  if (raw === 'cloudflare') return 'cloudflare'
  throw new Error(`Invalid TRUST_PROXY: ${JSON.stringify(raw)}. Use "cloudflare" or "1", or leave it unset.`)
}

function claimedAddress(req: Request, trust: TrustProxy): string {
  if (trust === 'cloudflare') return req.headers.get('cf-connecting-ip')?.trim() ?? ''
  if (trust === 'forwarded') return req.headers.get('x-forwarded-for')?.split(',')[0]?.trim() ?? ''
  return ''
}

/** The caller's rate-limit bucket: an IPv4 address, or an IPv6 address's /64 network. */
export function clientIp(req: Request, server: ServerLike | undefined, trust: TrustProxy): string {
  const claimed = claimedAddress(req, trust)
  const address = isIP(claimed) ? claimed : server?.requestIP(req)?.address
  return address ? addressBucket(address) : 'unknown'
}

/** The eight 16-bit groups of a valid IPv6 address (zone and embedded IPv4 tail allowed). */
function ipv6Groups(address: string): number[] {
  let text = address.split('%')[0] ?? ''
  const tailStart = text.lastIndexOf(':') + 1
  const tail = text.slice(tailStart)
  if (tail.includes('.')) {
    const [a = 0, b = 0, c = 0, d = 0] = tail.split('.').map(Number)
    text = `${text.slice(0, tailStart)}${((a << 8) | b).toString(16)}:${((c << 8) | d).toString(16)}`
  }
  const [head = '', rest] = text.split('::')
  const left = head ? head.split(':') : []
  const right = rest === undefined ? [] : rest ? rest.split(':') : []
  const zeros = rest === undefined ? [] : Array<string>(8 - left.length - right.length).fill('0')
  return [...left, ...zeros, ...right].map((group) => Number.parseInt(group, 16))
}

/**
 * IPv4 addresses as they are; IPv4-mapped IPv6 (`::ffff:a.b.c.d`) as IPv4; other IPv6 addresses
 * by their /64, the block one subscriber gets, so a client cannot rotate through its own /64.
 */
export function addressBucket(address: string): string {
  if (isIP(address) !== 6) return address
  const groups = ipv6Groups(address)
  const [g0, g1, g2, g3, g4, g5, g6 = 0, g7 = 0] = groups
  if (g0 === 0 && g1 === 0 && g2 === 0 && g3 === 0 && g4 === 0 && g5 === 0xffff) {
    return `${g6 >> 8}.${g6 & 255}.${g7 >> 8}.${g7 & 255}`
  }
  return `${groups.slice(0, 4).map((group) => group.toString(16)).join(':')}::/64`
}
