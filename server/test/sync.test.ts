import { describe, expect, test } from 'bun:test'
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createApp } from '../src/app.ts'
import { openDatabase } from '../src/db.ts'
import { MAX_GAMES_PER_USER, MAX_RECORDS_PER_USER, MAX_TOMBSTONES_PER_USER } from '../src/sync.ts'
import { DAY, expectError, MINUTE, PASSWORD, puzzle, setup, solution, START } from './helpers.ts'

const DAILY = 'daily:2026-12-02:medium'
const PRACTICE = 'practice:hard:14'

/** A saved game shaped like the app's `SavedGame`, without its undo history. */
function game(id: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  const givens = [...puzzle('2026-12-02', 'medium')].map(Number)
  const values = givens.map((given, index) => (given === 0 && index % 2 === 0 ? 5 : 0))
  return {
    id,
    kind: { daily: { _0: '2026-12-02' } },
    difficulty: 'medium',
    givens,
    solution: [...solution('2026-12-02', 'medium')].map(Number),
    values,
    notes: givens.map((_, index) => (index % 3 === 0 ? 0x1ff : 0)),
    elapsed: 61.5,
    mistakes: 1,
    hintsUsed: 0,
    usedNotes: true,
    autoNotes: false,
    completed: false,
    history: [],
    updatedAt: 786_400_000.25,
    ...overrides,
  }
}

function record(id: string, finishedAt: number, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id,
    seconds: 402,
    mistakes: 0,
    hints: 0,
    usedNotes: true,
    solvedOn: '2026-12-02',
    finishedAt,
    style: 'clean',
    appearance: 'dark',
    ...overrides,
  }
}

async function signedIn(name = 'ada') {
  const h = setup()
  const { token } = await h.register(name)
  return { h, token }
}

function userId(h: ReturnType<typeof setup>, name = 'ada'): number {
  return (h.db.query('SELECT id FROM users WHERE username = ?').get(name) as { id: number }).id
}

describe('sync routes need a session', () => {
  test('every route is 401 without a token', async () => {
    const h = setup()
    expectError(await h.call('GET', '/v1/me/sync'), 401, 'unauthorized')
    expectError(await h.call('PUT', `/v1/me/games/${DAILY}`, { body: { state: game(DAILY) } }), 401, 'unauthorized')
    expectError(await h.call('DELETE', `/v1/me/games/${DAILY}`), 401, 'unauthorized')
    expectError(await h.call('POST', '/v1/me/records', { body: { records: [record(DAILY, START)] } }), 401, 'unauthorized')
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states').get()).toEqual({ n: 0 })
  })

  test('players only ever see their own games and records', async () => {
    const { h, token } = await signedIn('ada')
    const bob = await h.register('bob')
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    await h.call('POST', '/v1/me/records', { token, body: { records: [record(PRACTICE, START)] } })
    const theirs = await h.call('GET', '/v1/me/sync', { token: bob.token })
    expect(theirs.body).toEqual({ cursor: 0, full: true, games: [], records: [] })
  })
})

describe('PUT /me/games/:id', () => {
  test('stores the state as sent and stamps it with server time', async () => {
    const { h, token } = await signedIn()
    const state = game(DAILY)
    const put = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state } })
    expect(put.status).toBe(200)
    expect(put.body).toEqual({ id: DAILY, updatedAt: START })
    const sync = await h.call('GET', '/v1/me/sync', { token })
    expect(sync.status).toBe(200)
    expect(sync.body).toEqual({ cursor: START, full: true, games: [{ id: DAILY, state, deleted: false, updatedAt: START }], records: [] })
  })

  test('each write takes a later stamp, and stamps never repeat or go back', async () => {
    const { h, token } = await signedIn()
    const first = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY, { elapsed: 10 }) } })
    // Same millisecond: the second write still gets a later stamp.
    const second = await h.call('PUT', `/v1/me/games/${DAILY}`, {
      token,
      body: { state: game(DAILY, { elapsed: 20 }), base: first.body.updatedAt },
    })
    expect(second.body.updatedAt).toBe(first.body.updatedAt + 1)
    h.advance(5 * MINUTE)
    const third = await h.call('PUT', `/v1/me/games/${PRACTICE}`, { token, body: { state: game(PRACTICE) } })
    expect(third.body.updatedAt).toBe(START + 5 * MINUTE)
    const sync = await h.call('GET', '/v1/me/sync', { token })
    expect(sync.body.games.map((g: { id: string; state: { elapsed: number } }) => [g.id, g.state.elapsed])).toEqual([
      [DAILY, 20],
      [PRACTICE, 61.5],
    ])
  })

  test('a write names the copy it was based on; one over a copy it has not seen is a conflict', async () => {
    const { h, token } = await signedIn()
    const first = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY, { elapsed: 10 }), base: null } })
    expect(first.status).toBe(200)
    // Another device that never saw the server's copy.
    expectError(await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY, { elapsed: 99 }) } }), 409, 'conflict')
    const second = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY, { elapsed: 20 }), base: first.body.updatedAt } })
    expect(second.status).toBe(200)
    // A device still on the first copy cannot put its older board back.
    const stale = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY, { elapsed: 30 }), base: first.body.updatedAt } })
    expectError(stale, 409, 'conflict')
    const sync = await h.call('GET', '/v1/me/sync', { token })
    expect(sync.body.games.map((g: { state: { elapsed: number }; updatedAt: number }) => [g.state.elapsed, g.updatedAt])).toEqual([
      [20, second.body.updatedAt],
    ])
  })

  test('a tombstone is a copy too: bringing the game back names it', async () => {
    const { h, token } = await signedIn()
    const removed = await h.call('DELETE', `/v1/me/games/${DAILY}`, { token })
    expectError(await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base: null } }), 409, 'conflict')
    const back = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base: removed.body.updatedAt } })
    expect(back.status).toBe(200)
  })

  test('a base that is not a stamp is refused', async () => {
    const { h, token } = await signedIn()
    for (const base of [-1, 1.5, '12', true, {}]) {
      expectError(await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base } }), 400, 'bad_request')
    }
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states').get()).toEqual({ n: 0 })
  })

  test('refuses a malformed id or state', async () => {
    const { h, token } = await signedIn()
    const bad: Array<[string, unknown]> = [
      ['daily:2026-02-30:medium', game('daily:2026-02-30:medium')],
      ['daily:2026-12-02:extreme', game('daily:2026-12-02:extreme')],
      ['practice:hard:0', game('practice:hard:0')],
      ['practice:hard:01', game('practice:hard:01')],
      ['practice:hard', game('practice:hard')],
      ['something', game('something')],
      [DAILY, undefined],
      [DAILY, 'a string'],
      [DAILY, game(PRACTICE)],
      [DAILY, game(DAILY, { givens: [1, 2, 3] })],
      [DAILY, game(DAILY, { values: Array(81).fill(10) })],
      [DAILY, game(DAILY, { values: Array(81).fill(-1) })],
      [DAILY, game(DAILY, { values: Array(81).fill(1.5) })],
      [DAILY, game(DAILY, { values: undefined })],
      [DAILY, game(DAILY, { notes: Array(81).fill(512) })],
      [DAILY, game(DAILY, { notes: Array(82).fill(0) })],
      [DAILY, game(DAILY, { solution: Array(81).fill(0) })],
      [DAILY, game(DAILY, { autoNotesHidden: Array(80).fill(0) })],
      [DAILY, game(DAILY, { elapsed: -1 })],
      [DAILY, game(DAILY, { mistakes: 'many' })],
    ]
    for (const [id, state] of bad) {
      expectError(await h.call('PUT', `/v1/me/games/${encodeURIComponent(id)}`, { token, body: { state } }), 400, 'bad_request')
    }
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states').get()).toEqual({ n: 0 })
    // Optional fields may be missing or null.
    const lean = game(DAILY, { solution: undefined, autoNotesHidden: null, elapsed: undefined })
    expect((await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: lean } })).status).toBe(200)
  })

  test('a state over 16 KB is payload_too_large', async () => {
    const { h, token } = await signedIn()
    const huge = game(DAILY, { history: Array(2000).fill({ cells: [{ index: 1, value: 0, notes: 0 }] }) })
    expectError(await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: huge } }), 413, 'payload_too_large')
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states').get()).toEqual({ n: 0 })
  })

  test('counts against the write limit', async () => {
    const { h, token } = await signedIn()
    let base: number | null = null
    for (let index = 0; index < 60; index++) {
      const put = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base } })
      expect(put.status).toBe(200)
      base = put.body.updatedAt
    }
    const limited = await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base } })
    expectError(limited, 429, 'rate_limited')
    expect(Number(limited.headers.get('retry-after'))).toBeGreaterThan(0)
  })
})

describe('DELETE /me/games/:id', () => {
  test('leaves a tombstone without the state, which a later write replaces', async () => {
    const { h, token } = await signedIn()
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    const { cursor } = (await h.call('GET', '/v1/me/sync', { token })).body
    h.advance(MINUTE)
    const removed = await h.call('DELETE', `/v1/me/games/${DAILY}`, { token })
    expect(removed.status).toBe(200)
    expect(removed.body).toEqual({ id: DAILY, updatedAt: START + MINUTE })
    expect(h.db.query('SELECT state, deleted FROM game_states').all()).toEqual([{ state: null, deleted: 1 }])
    const changes = await h.call('GET', `/v1/me/sync?since=${cursor}`, { token })
    expect(changes.body).toEqual({
      cursor: START + MINUTE,
      full: false,
      games: [{ id: DAILY, state: null, deleted: true, updatedAt: START + MINUTE }],
      records: [],
    })
    h.advance(MINUTE)
    // A write over the tombstone names it, as a device that saw it would.
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY), base: START + MINUTE } })
    const again = await h.call('GET', `/v1/me/sync?since=${changes.body.cursor}`, { token })
    expect(again.body.games).toEqual([{ id: DAILY, state: game(DAILY), deleted: false, updatedAt: START + 2 * MINUTE }])
  })

  test('a game the server never had still gets a tombstone; a bad id is refused', async () => {
    const { h, token } = await signedIn()
    const removed = await h.call('DELETE', `/v1/me/games/${PRACTICE}`, { token })
    expect(removed.body).toEqual({ id: PRACTICE, updatedAt: START })
    expect((await h.call('GET', '/v1/me/sync', { token })).body.games).toEqual([
      { id: PRACTICE, state: null, deleted: true, updatedAt: START },
    ])
    expectError(await h.call('DELETE', '/v1/me/games/practice:hard:x', { token }), 400, 'bad_request')
  })

  test('tombstones older than 30 days are pruned, and a cursor from before them gets everything', async () => {
    const { h, token } = await signedIn()
    await h.call('POST', '/v1/me/records', { token, body: { records: [record(PRACTICE, START)] } })
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    const before = (await h.call('GET', '/v1/me/sync', { token })).body.cursor
    h.advance(MINUTE)
    await h.call('DELETE', `/v1/me/games/${DAILY}`, { token })
    const seen = (await h.call('GET', `/v1/me/sync?since=${before}`, { token })).body.cursor
    expect(seen).toBe(START + MINUTE)

    h.advance(31 * DAY)
    const late = await h.call('GET', `/v1/me/sync?since=${before}`, { token })
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states').get()).toEqual({ n: 0 })
    // `before` predates the pruned tombstone: everything again, so the app can tell what is gone.
    expect(late.body).toEqual({ cursor: START + MINUTE, full: true, games: [], records: [record(PRACTICE, START)] })
    // A device that saw the tombstone carries on incrementally, though it was the latest change.
    const current = await h.call('GET', `/v1/me/sync?since=${seen}`, { token })
    expect(current.body).toEqual({ cursor: START + MINUTE, full: false, games: [], records: [] })
    // And later writes still land above that cursor.
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    const next = await h.call('GET', `/v1/me/sync?since=${seen}`, { token })
    expect(next.body.full).toBe(false)
    expect(next.body.games.map((g: { id: string }) => g.id)).toEqual([DAILY])
  })
})

describe('POST /me/records', () => {
  test('unions by id and keeps the earliest finish of each', async () => {
    const { h, token } = await signedIn()
    const first = record(DAILY, START - 2 * DAY, { seconds: 500 })
    const replay = record(DAILY, START, { seconds: 300 })
    const other = record(PRACTICE, START - DAY, { style: 'pixel', appearance: 'night' })
    expect((await h.call('POST', '/v1/me/records', { token, body: { records: [first, other] } })).status).toBe(204)
    const { cursor } = (await h.call('GET', '/v1/me/sync', { token })).body

    h.advance(MINUTE)
    // A later finish of a known puzzle is a replay: nothing changes, nothing is re-sent.
    expect((await h.call('POST', '/v1/me/records', { token, body: { records: [replay] } })).status).toBe(204)
    expect((await h.call('GET', `/v1/me/sync?since=${cursor}`, { token })).body).toEqual({ cursor, full: false, games: [], records: [] })

    // An earlier one (a device that solved it first, offline) replaces it and is sent again.
    h.advance(MINUTE)
    const earlier = record(DAILY, START - 3 * DAY, { seconds: 640 })
    await h.call('POST', '/v1/me/records', { token, body: { records: [earlier] } })
    const changed = await h.call('GET', `/v1/me/sync?since=${cursor}`, { token })
    expect(changed.body).toEqual({ cursor: START + 2 * MINUTE, full: false, games: [], records: [earlier] })
    const everything = await h.call('GET', '/v1/me/sync', { token })
    expect(everything.body.records).toEqual([other, earlier])
  })

  test('within one batch, the earliest finish of an id wins too, and unknown keys are kept', async () => {
    const { h, token } = await signedIn()
    const later = record(DAILY, START, { seconds: 1 })
    const sooner = record(DAILY, START - DAY, { seconds: 2, game: 'sudoku' })
    await h.call('POST', '/v1/me/records', { token, body: { records: [later, sooner, later] } })
    expect((await h.call('GET', '/v1/me/sync', { token })).body.records).toEqual([sooner])
  })

  test('takes 1 to 50 records per request', async () => {
    const { h, token } = await signedIn()
    const fifty = Array.from({ length: 50 }, (_, index) => record(`practice:easy:${index + 1}`, START - index))
    expect((await h.call('POST', '/v1/me/records', { token, body: { records: fifty } })).status).toBe(204)
    const more = [...fifty, record('practice:easy:51', START)]
    expectError(await h.call('POST', '/v1/me/records', { token, body: { records: more } }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/me/records', { token, body: { records: [] } }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/me/records', { token, body: {} }), 400, 'bad_request')
    expect(h.db.query('SELECT COUNT(*) AS n FROM solve_records').get()).toEqual({ n: 50 })
  })

  test('refuses a batch with any malformed record, storing none of it', async () => {
    const { h, token } = await signedIn()
    const bad = [
      'not an object',
      record('daily:2026-13-01:easy', START),
      record(DAILY, START, { seconds: -1 }),
      record(DAILY, START, { seconds: 'fast' }),
      record(DAILY, START, { mistakes: 1.5 }),
      record(DAILY, START, { hints: undefined }),
      record(DAILY, START, { usedNotes: 'yes' }),
      record(DAILY, START, { solvedOn: '2026-12-32' }),
      record(DAILY, START + 0.5),
      record(DAILY, -1),
      record(DAILY, START, { style: 'Book' }),
      record(DAILY, START, { appearance: undefined }),
      record(DAILY, START, { note: 'x'.repeat(1024) }),
    ]
    for (const item of bad) {
      const reply = await h.call('POST', '/v1/me/records', { token, body: { records: [record(PRACTICE, START), item] } })
      expectError(reply, 400, 'bad_request')
    }
    expect(h.db.query('SELECT COUNT(*) AS n FROM solve_records').get()).toEqual({ n: 0 })
  })
})

describe('GET /me/sync', () => {
  test('a cursor returns only what changed after it, games and records alike', async () => {
    const { h, token } = await signedIn()
    const empty = await h.call('GET', '/v1/me/sync', { token })
    expect(empty.body).toEqual({ cursor: 0, full: true, games: [], records: [] })

    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    const first = await h.call('GET', `/v1/me/sync?since=${empty.body.cursor}`, { token })
    expect(first.body.full).toBe(false)
    expect(first.body.games.map((g: { id: string }) => g.id)).toEqual([DAILY])
    expect((await h.call('GET', `/v1/me/sync?since=${first.body.cursor}`, { token })).body).toEqual({
      cursor: first.body.cursor,
      full: false,
      games: [],
      records: [],
    })

    h.advance(MINUTE)
    await h.call('POST', '/v1/me/records', { token, body: { records: [record(DAILY, START)] } })
    await h.call('DELETE', `/v1/me/games/${DAILY}`, { token })
    await h.call('PUT', `/v1/me/games/${PRACTICE}`, { token, body: { state: game(PRACTICE) } })
    const next = await h.call('GET', `/v1/me/sync?since=${first.body.cursor}`, { token })
    expect(next.body.cursor).toBe(START + MINUTE + 2)
    expect(next.body.records).toEqual([record(DAILY, START)])
    expect(next.body.games.map((g: { id: string; deleted: boolean; updatedAt: number }) => [g.id, g.deleted, g.updatedAt])).toEqual([
      [DAILY, true, START + MINUTE + 1],
      [PRACTICE, false, START + MINUTE + 2],
    ])
  })

  test('a cursor ahead of the server (a restored backup, another account) gets everything', async () => {
    const { h, token } = await signedIn()
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    const reply = await h.call('GET', `/v1/me/sync?since=${START + DAY}`, { token })
    expect(reply.body.full).toBe(true)
    expect(reply.body.cursor).toBe(START)
    expect(reply.body.games.length).toBe(1)
  })

  test('refuses a since that is not a cursor', async () => {
    const { h, token } = await signedIn()
    for (const since of ['', '-1', '1.5', 'abc', '1e9', '12345678901234567']) {
      expectError(await h.call('GET', `/v1/me/sync?since=${since}`, { token }), 400, 'bad_request')
    }
  })

  test('the log names the route, never the puzzle id', async () => {
    const { h, token } = await signedIn()
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    expect(h.lines.some((line) => line.startsWith('PUT /v1/me/games/:id 200'))).toBe(true)
    expect(h.lines.some((line) => line.includes('2026-12-02'))).toBe(false)
  })
})

describe('deleting the account', () => {
  test('removes synced games, tombstones, records and the pruning horizon', async () => {
    const { h, token } = await signedIn()
    const bob = await h.register('bob')
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token, body: { state: game(DAILY) } })
    await h.call('DELETE', `/v1/me/games/${PRACTICE}`, { token })
    await h.call('POST', '/v1/me/records', { token, body: { records: [record(DAILY, START)] } })
    await h.call('PUT', `/v1/me/games/${DAILY}`, { token: bob.token, body: { state: game(DAILY) } })
    h.advance(31 * DAY)
    await h.call('GET', '/v1/me/sync', { token })
    await h.call('DELETE', `/v1/me/games/${PRACTICE}`, { token })
    expect(h.db.query('SELECT COUNT(*) AS n FROM sync_horizons').get()).toEqual({ n: 1 })

    expect((await h.call('DELETE', '/v1/me', { token, body: { password: PASSWORD } })).status).toBe(204)
    expect(h.db.query('SELECT COUNT(*) AS n FROM sync_horizons').get()).toEqual({ n: 0 })
    expect(h.db.query('SELECT COUNT(*) AS n FROM solve_records').get()).toEqual({ n: 0 })
    // Bob's game stays.
    expect(h.db.query('SELECT puzzle_id FROM game_states').all()).toEqual([{ puzzle_id: DAILY }])
  })

  test('leaves no copy of a deleted game or the account in the database file', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'quod-sync-residue-'))
    try {
      const path = join(dir, 'quod.sqlite')
      const db = openDatabase(path)
      const app = createApp({ db, log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })
      const call = (method: string, route: string, body?: unknown, token?: string) =>
        app(
          new Request(`http://quod.test/v1${route}`, {
            method,
            body: body === undefined ? undefined : JSON.stringify(body),
            headers: token ? { Authorization: `Bearer ${token}` } : {},
          }),
        )
      const registered = await call('POST', '/auth/register', { username: 'leaver', password: PASSWORD })
      const { token } = (await registered.json()) as { token: string }
      const marker = 'SYNC-RESIDUE-MARKER'
      expect((await call('PUT', `/me/games/${DAILY}`, { state: game(DAILY, { marker }) }, token)).status).toBe(200)
      expect((await call('PUT', `/me/games/${PRACTICE}`, { state: game(PRACTICE, { marker }) }, token)).status).toBe(200)
      expect((await call('POST', '/me/records', { records: [record(DAILY, START, { marker })] }, token)).status).toBe(204)
      db.run('PRAGMA wal_checkpoint(TRUNCATE)')
      expect((await call('DELETE', `/me/games/${PRACTICE}`, undefined, token)).status).toBe(200)
      expect((await call('DELETE', '/me', { password: PASSWORD }, token)).status).toBe(204)
      db.run('PRAGMA wal_checkpoint(TRUNCATE)')
      const copies = (file: string) => (existsSync(file) ? readFileSync(file).toString('latin1').split(marker).length - 1 : 0)
      expect(copies(path) + copies(`${path}-wal`)).toBe(0)
      db.close()
    } finally {
      rmSync(dir, { recursive: true, force: true })
    }
  })
})

describe('what one account can store', () => {
  test(`at most ${MAX_GAMES_PER_USER} puzzles in progress; a known one still updates`, async () => {
    const { h, token } = await signedIn()
    const id = userId(h)
    const insert = h.db.query('INSERT INTO game_states (user_id, puzzle_id, state, updated_at, deleted) VALUES (?, ?, ?, ?, 0)')
    h.db.transaction(() => {
      for (let n = 1; n <= MAX_GAMES_PER_USER; n++) insert.run(id, `practice:easy:${n}`, '{}', n)
    })()
    expectError(await h.call('PUT', `/v1/me/games/${PRACTICE}`, { token, body: { state: game(PRACTICE) } }), 400, 'bad_request')
    const known = 'practice:easy:7'
    expect((await h.call('PUT', `/v1/me/games/${known}`, { token, body: { state: game(known), base: 7 } })).status).toBe(200)
    // Finishing one makes room.
    expect((await h.call('DELETE', `/v1/me/games/${known}`, { token })).status).toBe(200)
    expect((await h.call('PUT', `/v1/me/games/${PRACTICE}`, { token, body: { state: game(PRACTICE) } })).status).toBe(200)
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states WHERE deleted = 0').get()).toEqual({ n: MAX_GAMES_PER_USER })
  })

  test(`at most ${MAX_TOMBSTONES_PER_USER} tombstones; the oldest go, and a cursor from before them gets everything`, async () => {
    const { h, token } = await signedIn()
    const id = userId(h)
    const insert = h.db.query('INSERT INTO game_states (user_id, puzzle_id, state, updated_at, deleted) VALUES (?, ?, NULL, ?, 1)')
    h.db.transaction(() => {
      for (let n = 1; n <= MAX_TOMBSTONES_PER_USER; n++) insert.run(id, `practice:easy:${n}`, START - 10 * MAX_TOMBSTONES_PER_USER + n)
    })()
    const seenOldest = START - 10 * MAX_TOMBSTONES_PER_USER + 1
    const seenAll = (await h.call('GET', '/v1/me/sync', { token })).body.cursor
    expect((await h.call('DELETE', `/v1/me/games/${PRACTICE}`, { token })).status).toBe(200)
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states WHERE user_id = ? AND deleted = 1').get(id)).toEqual({ n: MAX_TOMBSTONES_PER_USER })
    expect(h.db.query('SELECT COUNT(*) AS n FROM game_states WHERE puzzle_id = ?').get('practice:easy:1')).toEqual({ n: 0 })
    expect((await h.call('GET', `/v1/me/sync?since=${seenOldest - 1}`, { token })).body.full).toBe(true)
    const current = await h.call('GET', `/v1/me/sync?since=${seenAll}`, { token })
    expect(current.body.full).toBe(false)
    expect(current.body.games.map((g: { id: string }) => g.id)).toEqual([PRACTICE])
  })

  test(`at most ${MAX_RECORDS_PER_USER} solve records; a known one can still move earlier`, async () => {
    const { h, token } = await signedIn()
    const id = userId(h)
    const insert = h.db.query('INSERT INTO solve_records (user_id, record_id, record, finished_at, updated_at) VALUES (?, ?, ?, ?, ?)')
    h.db.transaction(() => {
      for (let n = 1; n < MAX_RECORDS_PER_USER; n++) insert.run(id, `practice:easy:${n}`, '{}', START, START)
    })()
    // One place left: a batch with two new solves is refused whole, one new solve fits.
    const two = [record('practice:hard:1', START), record('practice:hard:2', START)]
    expectError(await h.call('POST', '/v1/me/records', { token, body: { records: two } }), 400, 'bad_request')
    expect((await h.call('POST', '/v1/me/records', { token, body: { records: [two[0]] } })).status).toBe(204)
    expectError(await h.call('POST', '/v1/me/records', { token, body: { records: [two[1]] } }), 400, 'bad_request')
    const earlier = record('practice:easy:3', START - DAY)
    expect((await h.call('POST', '/v1/me/records', { token, body: { records: [earlier] } })).status).toBe(204)
    expect(h.db.query('SELECT COUNT(*) AS n FROM solve_records').get()).toEqual({ n: MAX_RECORDS_PER_USER })
    expect(h.db.query('SELECT finished_at FROM solve_records WHERE record_id = ?').get('practice:easy:3')).toEqual({ finished_at: START - DAY })
  })
})
