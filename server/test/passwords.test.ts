import { describe, expect, test } from 'bun:test'
import { createApp } from '../src/app.ts'
import { openDatabase } from '../src/db.ts'
import { HttpError } from '../src/http.ts'
import { createGate } from '../src/passwords.ts'
import { PASSWORD } from './helpers.ts'

function deferred(): { promise: Promise<void>; resolve: () => void } {
  let resolve = () => {}
  const promise = new Promise<void>((done) => {
    resolve = done
  })
  return { promise, resolve }
}

describe('argon2 gate', () => {
  test('runs at most `concurrency` tasks, queues `queue` more, and refuses the rest with 429', async () => {
    const run = createGate({ concurrency: 2, queue: 1 })
    let active = 0
    let peak = 0
    const releases = Array.from({ length: 4 }, deferred)
    const task = (index: number) => async () => {
      active++
      peak = Math.max(peak, active)
      await releases[index]?.promise
      active--
      return index
    }
    const outcomes = [0, 1, 2, 3].map((index) => run(task(index)).then((value) => ({ value }), (error: unknown) => ({ error })))
    await Promise.resolve()
    for (const release of releases) release.resolve()
    const settled = await Promise.all(outcomes)
    expect(settled.slice(0, 3)).toEqual([{ value: 0 }, { value: 1 }, { value: 2 }])
    const refused = settled[3] as { error: HttpError }
    expect(refused.error).toBeInstanceOf(HttpError)
    expect(refused.error.code).toBe('rate_limited')
    expect(Number(refused.error.headers['Retry-After'])).toBeGreaterThanOrEqual(1)
    expect(peak).toBe(2)
  })

  test('a task that throws before hashing frees its slot', async () => {
    const run = createGate({ concurrency: 1, queue: 0 })
    await expect(run(async () => 1, () => {
      throw new Error('over the limit')
    })).rejects.toThrow('over the limit')
    expect(await run(async () => 2)).toBe(2)
  })

  test('a burst of logins beyond the queue gets 429 rate_limited with Retry-After', async () => {
    const app = createApp({
      db: openDatabase(':memory:'),
      log: () => {},
      trustProxy: 'forwarded',
      passwordCost: { memoryCost: 1024, timeCost: 1 },
      passwordGate: { concurrency: 1, queue: 2 },
    })
    const login = (i: number) =>
      app(
        new Request('http://quod.test/v1/auth/login', {
          method: 'POST',
          headers: { 'X-Forwarded-For': `10.9.${i >> 8}.${i & 255}` },
          body: JSON.stringify({ username: `nobody${i}`, password: PASSWORD }),
        }),
      )
    const replies = await Promise.all(Array.from({ length: 20 }, (_, i) => login(i)))
    const statuses = replies.map((reply) => reply.status)
    expect(statuses.every((status) => status === 401 || status === 429)).toBe(true)
    expect(statuses.filter((status) => status === 429).length).toBeGreaterThan(0)
    for (const reply of replies.filter((r) => r.status === 429)) {
      expect(reply.headers.get('Retry-After')).toBe('1')
      expect(((await reply.json()) as { error: { code: string } }).error.code).toBe('rate_limited')
    }
  })
})
