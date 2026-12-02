/** GET /health: no auth, no database work. */

import type { Deps } from '../deps.ts'
import { json } from '../http.ts'
import { publicRoute, type Route } from '../router.ts'

export function healthRoutes(deps: Deps): Route[] {
  return [publicRoute('GET', '/v1/health', () => json(200, { ok: true, version: deps.version }))]
}
