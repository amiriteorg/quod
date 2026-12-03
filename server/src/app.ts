/** The HTTP application as a plain fetch handler, so tests can inject a database and a clock. */

import type { Database } from 'bun:sqlite'
import { createDeps, spend, type Deps } from './deps.ts'
import { settleErasures } from './erasures.ts'
import { assertDeclaredSize, errorClass, errorResponse, HttpError } from './http.ts'
import type { GateOptions, HashCost } from './passwords.ts'
import { clientIp, type ServerLike, type TrustProxy } from './ratelimit.ts'
import { createRouter, type Route } from './router.ts'
import { authRoutes } from './routes/auth.ts'
import { friendRoutes } from './routes/friends.ts'
import { healthRoutes } from './routes/health.ts'
import { leaderboardRoutes } from './routes/leaderboards.ts'
import { meRoutes } from './routes/me.ts'
import { safetyRoutes } from './routes/safety.ts'
import { scoreRoutes } from './routes/scores.ts'
import { syncRoutes } from './routes/sync.ts'
import { userRoutes } from './routes/users.ts'
import { reconcileAllUserStats } from './stats.ts'

export type AppOptions = {
  db: Database
  /** Milliseconds since the epoch. Defaults to Date.now. */
  now?: () => number
  version?: string
  /** Where the client address comes from; see `TrustProxy` in ratelimit.ts. Defaults to the TCP peer. */
  trustProxy?: TrustProxy
  /**
   * Receives one line per request: method, route pattern, status, duration. An unexpected error
   * adds one line with the method, route pattern and error class. Never bodies, headers or IPs.
   */
  log?: (line: string) => void
  /** Lower argon2id cost, for tests only. */
  passwordCost?: HashCost
  /** How many argon2 runs at once, and how many may queue. Defaults to half the cores and 32. */
  passwordGate?: GateOptions
  /**
   * Where erasure notes are exported (src/erasures.ts), normally erasures.json next to the database.
   * At startup the file is imported and every note applied again. None: notes stay in the database.
   */
  erasuresPath?: string
}

export type FetchHandler = (req: Request, server?: ServerLike) => Promise<Response>

function allRoutes(deps: Deps): Route[] {
  return [
    ...healthRoutes(deps),
    ...authRoutes(deps),
    ...meRoutes(deps),
    ...syncRoutes(deps),
    ...userRoutes(deps),
    ...scoreRoutes(deps),
    ...leaderboardRoutes(deps),
    ...friendRoutes(deps),
    ...safetyRoutes(deps),
  ]
}

export function createApp(options: AppOptions): FetchHandler {
  const deps = createDeps({
    db: options.db,
    now: options.now ?? Date.now,
    version: options.version ?? 'dev',
    passwordCost: options.passwordCost,
    passwordGate: options.passwordGate,
    erasuresPath: options.erasuresPath,
  })
  // Before anything reads the accounts: a restored database forgets what was deleted after it was
  // made. Reported only when that changed something (the request log stays one line per request).
  const erasures = settleErasures(deps.db, options.erasuresPath, deps.now())
  if (erasures.added + erasures.removed + erasures.skipped > 0) {
    console.log(`erasures: ${erasures.added} notes imported, ${erasures.removed} accounts or images removed again, ${erasures.skipped} unreadable lines skipped, ${erasures.kept} notes kept`)
  }
  reconcileAllUserStats(deps.db, deps.now())
  const router = createRouter(allRoutes(deps))
  const trustProxy = options.trustProxy ?? 'none'
  const log = options.log ?? ((line: string) => console.log(line))

  async function handle(req: Request, url: URL, server: ServerLike | undefined, match: ReturnType<typeof router.match>): Promise<Response> {
    if (match.kind === 'none') throw new HttpError('not_found')
    if (match.kind === 'method') {
      const allow = [...match.allow, 'OPTIONS'].join(', ')
      if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: { Allow: allow } })
      throw new HttpError('method_not_allowed', undefined, { Allow: allow })
    }
    const { route, params } = match
    assertDeclaredSize(req, route.maxBodyBytes)
    const ip = clientIp(req, server, trustProxy)
    if (route.authLimited) spend(deps.limits.authByIp, ip)
    const session = route.auth ? deps.sessions.authenticate(req.headers.get('authorization')) : null
    if (route.auth && !session) throw new HttpError('unauthorized')
    if (session && req.method !== 'GET') spend(deps.limits.writesByUser, String(session.userId))
    return route.run({ req, url, params, ip, session })
  }

  return async (req, server) => {
    const started = performance.now()
    const url = new URL(req.url)
    const match = router.match(req.method, url.pathname)
    // Logs name the route pattern (/v1/users/:username), never the concrete path, so no username,
    // date or other request detail is written down. IP addresses are never logged.
    const routeName = match.kind === 'found' ? `/${match.route.segments.join('/')}` : '(unmatched)'
    let response: Response
    try {
      response = await handle(req, url, server, match)
    } catch (error) {
      if (error instanceof HttpError) {
        response = errorResponse(error)
      } else {
        // The class only: a message or stack can quote request data, which logs never hold.
        log(`error ${req.method} ${routeName}: ${errorClass(error)}`)
        response = errorResponse(new HttpError('internal'))
      }
    }
    log(`${req.method} ${routeName} ${response.status} ${(performance.now() - started).toFixed(1)}ms`)
    return response
  }
}
