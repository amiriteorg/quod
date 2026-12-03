/** Test harness: a fresh in-memory database, a fake clock and cheap argon2id per app. */

import type { Database } from 'bun:sqlite'
import { createApp } from '../src/app.ts'
import { openDatabase } from '../src/db.ts'
import { generate } from '../src/engine/generate.ts'
import type { Difficulty } from '../src/engine/grader.ts'
import { dailySeed } from '../src/puzzles.ts'
import type { TrustProxy } from '../src/ratelimit.ts'

/** 2026-12-02T12:00:00Z */
export const START = Date.UTC(2026, 11, 2, 12, 0, 0)
export const MINUTE = 60_000
export const HOUR = 60 * MINUTE
export const DAY = 24 * HOUR
export const PASSWORD = 'correct horse battery'

// `any` on purpose: tests poke at response bodies loosely; the server's own types live in src/.
export type Json = any

export type Reply = { status: number; body: Json; headers: Headers; text: string }

type RequestBody = NonNullable<RequestInit['body']>

export type CallOptions = {
  token?: string
  body?: unknown
  rawBody?: RequestBody
  ip?: string
  headers?: Record<string, string>
}

export type Harness = ReturnType<typeof setup>

let ipCounter = 0
function freshIp(): string {
  ipCounter++
  return `10.${(ipCounter >> 16) & 255}.${(ipCounter >> 8) & 255}.${ipCounter & 255}`
}

/** `db` and `erasuresPath` stand in for a server on a database file (default: in memory, no export). */
export function setup(options: { trustProxy?: TrustProxy; start?: number; db?: Database; erasuresPath?: string } = {}) {
  const db: Database = options.db ?? openDatabase(':memory:')
  let clock = options.start ?? START
  const lines: string[] = []
  const app = createApp({
    db,
    now: () => clock,
    version: 'test',
    trustProxy: options.trustProxy ?? 'forwarded',
    log: (line) => lines.push(line),
    passwordCost: { memoryCost: 1024, timeCost: 1 },
    erasuresPath: options.erasuresPath,
  })

  async function call(method: string, path: string, opts: CallOptions = {}): Promise<Reply> {
    const headers: Record<string, string> = { 'X-Forwarded-For': opts.ip ?? '192.0.2.1', ...opts.headers }
    if (opts.token) headers.Authorization = `Bearer ${opts.token}`
    let body: RequestBody | undefined = opts.rawBody
    if (opts.body !== undefined) {
      body = JSON.stringify(opts.body)
      headers['Content-Type'] = 'application/json'
    }
    const response = await app(new Request(`http://quod.test${path}`, { method, headers, body }))
    const text = await response.text()
    let parsed: Json = null
    if (text) parsed = JSON.parse(text)
    return { status: response.status, body: parsed, headers: response.headers, text }
  }

  /** Register from a fresh IP so the per-IP auth limit never interferes. */
  async function register(username: string, password = PASSWORD): Promise<{ token: string; profile: Json }> {
    const reply = await call('POST', '/v1/auth/register', { body: { username, password }, ip: freshIp() })
    if (reply.status !== 201) throw new Error(`register ${username}: ${reply.status} ${reply.text}`)
    return reply.body
  }

  async function login(username: string, password = PASSWORD, ip = freshIp()): Promise<Reply> {
    return call('POST', '/v1/auth/login', { body: { username, password }, ip })
  }

  return {
    db,
    app,
    call,
    register,
    login,
    lines,
    freshIp,
    advance(ms: number) {
      clock += ms
    },
    now: () => clock,
  }
}

export function solution(date: string, difficulty: Difficulty): string {
  return generate(dailySeed(date, difficulty), difficulty).solution.join('')
}

export function puzzle(date: string, difficulty: Difficulty): string {
  return generate(dailySeed(date, difficulty), difficulty).puzzle.join('')
}

export function score(date: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  const difficulty = (overrides.difficulty as Difficulty | undefined) ?? 'medium'
  return {
    date,
    difficulty,
    seconds: 402,
    mistakes: 0,
    hints: 0,
    grid: solution(date, difficulty),
    solvedOn: date,
    ...overrides,
  }
}

export function expectError(reply: Reply, status: number, code: string): void {
  if (reply.status !== status || reply.body?.error?.code !== code) {
    throw new Error(`expected ${status} ${code}, got ${reply.status} ${reply.text}`)
  }
  if (typeof reply.body.error.message !== 'string' || Object.keys(reply.body).length !== 1) {
    throw new Error(`bad error shape: ${reply.text}`)
  }
}
