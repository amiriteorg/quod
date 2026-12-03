/** Process entry: configuration from the environment, then Bun.serve. */

import { mkdirSync } from 'node:fs'
import { dirname } from 'node:path'
import { createApp } from './app.ts'
import { openDatabase } from './db.ts'
import { errorResponse, HttpError } from './http.ts'
import { parseTrustProxy } from './ratelimit.ts'

function readPort(raw: string | undefined): number {
  const port = Number(raw ?? 8787)
  if (!Number.isInteger(port) || port < 1 || port > 65_535) throw new Error(`Invalid PORT: ${raw}`)
  return port
}

const port = readPort(process.env.PORT)
const databasePath = process.env.DATABASE_PATH ?? './data/quod.sqlite'
const version = process.env.VERSION ?? 'dev'
const trustProxy = parseTrustProxy(process.env.TRUST_PROXY)

if (databasePath !== ':memory:') mkdirSync(dirname(databasePath), { recursive: true })
const db = openDatabase(databasePath)
const app = createApp({ db, version, trustProxy })

const server = Bun.serve({
  port,
  hostname: '0.0.0.0',
  // The app enforces the 16 KB JSON cap with a proper error; this is only a backstop.
  maxRequestBodySize: 1024 * 1024,
  fetch: (req, srv) => app(req, srv),
  error(error) {
    console.error(`unhandled: ${error.stack ?? error.message}`)
    return errorResponse(new HttpError('internal'))
  },
})

console.log(`quod-api ${version} listening on :${server.port} (client address: ${trustProxy})`)

function shutdown(signal: string): void {
  console.log(`${signal}: shutting down`)
  void server.stop().finally(() => {
    db.close()
    process.exit(0)
  })
}

process.on('SIGTERM', () => shutdown('SIGTERM'))
process.on('SIGINT', () => shutdown('SIGINT'))
