/** A small path router: literal segments and `:param` segments, no wildcards. */

import { HttpError } from './http.ts'
import type { Session } from './sessions.ts'

export type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export type Ctx = {
  req: Request
  url: URL
  params: Record<string, string>
  ip: string
  session: Session | null
}

export type UserCtx = Ctx & { session: Session }

type Result = Response | Promise<Response>

export type Route = {
  method: Method
  segments: readonly string[]
  /** Requires a valid bearer token. */
  auth: boolean
  /** Counts against the per-IP auth limit. */
  authLimited: boolean
  /** Overrides the default 16 KB body cap for binary uploads. */
  maxBodyBytes?: number
  run(ctx: Ctx): Result
}

type RouteOptions = { authLimited?: boolean; maxBodyBytes?: number }

function split(path: string): string[] {
  return path.split('/').slice(1)
}

export function publicRoute(method: Method, path: string, handler: (ctx: Ctx) => Result, options: RouteOptions = {}): Route {
  return {
    method,
    segments: split(path),
    auth: false,
    authLimited: options.authLimited ?? false,
    maxBodyBytes: options.maxBodyBytes,
    run: handler,
  }
}

export function userRoute(method: Method, path: string, handler: (ctx: UserCtx) => Result, options: RouteOptions = {}): Route {
  return {
    method,
    segments: split(path),
    auth: true,
    authLimited: options.authLimited ?? false,
    maxBodyBytes: options.maxBodyBytes,
    run(ctx) {
      const { session } = ctx
      if (!session) throw new HttpError('unauthorized')
      return handler({ ...ctx, session })
    },
  }
}

export type Match =
  | { kind: 'found'; route: Route; params: Record<string, string> }
  | { kind: 'method'; allow: Method[] }
  | { kind: 'none' }

function matchPath(segments: readonly string[], parts: readonly string[]): Record<string, string> | null {
  if (segments.length !== parts.length) return null
  const params: Record<string, string> = {}
  for (let index = 0; index < segments.length; index++) {
    const segment = segments[index] ?? ''
    const part = parts[index] ?? ''
    if (segment.startsWith(':')) {
      if (!part) return null
      try {
        params[segment.slice(1)] = decodeURIComponent(part)
      } catch {
        return null
      }
    } else if (segment !== part) {
      return null
    }
  }
  return params
}

export function createRouter(routes: readonly Route[]): { match(method: string, pathname: string): Match } {
  return {
    match(method, pathname) {
      const parts = split(pathname)
      const allow: Method[] = []
      for (const route of routes) {
        const params = matchPath(route.segments, parts)
        if (!params) continue
        if (route.method === method) return { kind: 'found', route, params }
        allow.push(route.method)
      }
      return allow.length ? { kind: 'method', allow } : { kind: 'none' }
    },
  }
}
