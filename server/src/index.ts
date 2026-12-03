/** Process entry: configuration from the environment, then Bun.serve. */

import { mkdirSync } from 'node:fs'
import { dirname } from 'node:path'
import { createApp } from './app.ts'
import { openDatabase } from './db.ts'
import { erasuresPathFor } from './erasures.ts'
import { errorClass, errorResponse, HttpError } from './http.ts'
import { defaultGate } from './passwords.ts'
import { parseTrustProxy } from './ratelimit.ts'

function readPort(raw: string | undefined): number {
  const port = Number(raw ?? 8787)
  if (!Number.isInteger(port) || port < 1 || port > 65_535) throw new Error(`Invalid PORT: ${raw}`)
  return port
}

/** argon2 runs at once. Set it to match a container CPU limit, which the core count does not see. */
function readConcurrency(raw: string | undefined): number | undefined {
  if (raw === undefined || raw === '') return undefined
  const value = Number(raw)
  if (!Number.isInteger(value) || value < 1 || value > 64) throw new Error(`Invalid ARGON2_CONCURRENCY: ${raw}`)
  return value
}

const port = readPort(process.env.PORT)
const databasePath = process.env.DATABASE_PATH ?? './data/quod.sqlite'
const version = process.env.VERSION ?? 'dev'
const trustProxy = parseTrustProxy(process.env.TRUST_PROXY)
const passwordGate = defaultGate(readConcurrency(process.env.ARGON2_CONCURRENCY))

if (databasePath !== ':memory:') mkdirSync(dirname(databasePath), { recursive: true })
const db = openDatabase(databasePath)
const app = createApp({ db, version, trustProxy, passwordGate, erasuresPath: erasuresPathFor(databasePath) })

const server = Bun.serve({
  port,
  hostname: '0.0.0.0',
  // The app enforces the 16 KB JSON cap with a proper error; this is only a backstop.
  maxRequestBodySize: 1024 * 1024,
  fetch: (req, srv) => app(req, srv),
  error(error) {
    console.error(`unhandled: ${errorClass(error)}`)
    return errorResponse(new HttpError('internal'))
  },
})

console.log(`quod-api ${version} listening on :${server.port} (client address: ${trustProxy}, argon2: ${passwordGate.concurrency} at once)`)

function shutdown(signal: string): void {
  console.log(`${signal}: shutting down`)
  void server.stop().finally(() => {
    db.close()
    process.exit(0)
  })
}

process.on('SIGTERM', () => shutdown('SIGTERM'))
process.on('SIGINT', () => shutdown('SIGINT'))
