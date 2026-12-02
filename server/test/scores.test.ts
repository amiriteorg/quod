import { describe, expect, test } from 'bun:test'
import { expectError, puzzle, score, setup, solution } from './helpers.ts'

const TODAY = '2026-12-02'

describe('POST /scores: verification', () => {
  test('accepts the right grid for each difficulty', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    for (const difficulty of ['easy', 'medium', 'hard'] as const) {
      const reply = await h.call('POST', '/v1/scores', { token, body: score(TODAY, { difficulty, seconds: 300 }) })
      expect(reply.status).toBe(201)
      expect(reply.body).toEqual({ ranked: true, rank: 1, total: 1, best: 300 })
    }
  })

  test('a wrong grid is invalid_solution', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const wrongDay = solution('2026-12-01', 'medium')
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: wrongDay }) }), 400, 'invalid_solution')
    const otherDifficulty = solution(TODAY, 'hard')
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: otherDifficulty }) }), 400, 'invalid_solution')
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: puzzle(TODAY, 'medium') }) }), 400, 'invalid_solution')
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: '1'.repeat(81) }) }), 400, 'invalid_solution')
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: 'short' }) }), 400, 'invalid_solution')
    expect(h.db.query('SELECT COUNT(*) AS n FROM scores').get()).toEqual({ n: 0 })
  })

  test('a grid that contradicts a given is invalid_solution', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const givens = puzzle(TODAY, 'medium')
    const grid = solution(TODAY, 'medium').split('')
    const at = givens.split('').findIndex((digit) => digit !== '0')
    grid[at] = grid[at] === '9' ? '1' : String(Number(grid[at]) + 1)
    expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { grid: grid.join('') }) }), 400, 'invalid_solution')
  })

  test('seconds outside 10...86400 are implausible', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    for (const seconds of [9, 0, -5, 86_401]) {
      expectError(await h.call('POST', '/v1/scores', { token, body: score(TODAY, { seconds }) }), 400, 'implausible_time')
    }
    for (const seconds of [10, 86_400]) {
      expect((await h.call('POST', '/v1/scores', { token, body: score(TODAY, { seconds }) })).status).toBe(201)
    }
  })

  test('a date more than a day ahead of the server is future_date', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('POST', '/v1/scores', { token, body: score('2026-12-04') }), 400, 'future_date')
    const tomorrow = await h.call('POST', '/v1/scores', { token, body: score('2026-12-03') })
    expect(tomorrow.status).toBe(201)
    expect(tomorrow.body.ranked).toBe(true)
  })

  test('malformed submissions are bad requests', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const bad = [
      score(TODAY, { date: '2026-12-32' }),
      { ...score(TODAY), difficulty: 'expert' },
      score(TODAY, { seconds: '402' }),
      score(TODAY, { seconds: 402.5 }),
      score(TODAY, { mistakes: -1 }),
      score(TODAY, { hints: null }),
      score(TODAY, { grid: 548 }),
      score(TODAY, { solvedOn: 'today' }),
      score('2025-12-31'),
    ]
    for (const body of bad) expectError(await h.call('POST', '/v1/scores', { token, body }), 400, 'bad_request')
  })
})

describe('POST /scores: ranking', () => {
  test('hints make a score unranked', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('POST', '/v1/scores', { token, body: score(TODAY, { hints: 1 }) })
    expect(reply.status).toBe(201)
    expect(reply.body).toEqual({ ranked: false, rank: null, total: null, best: 402 })
  })

  test('solvedOn different from date is unranked', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('POST', '/v1/scores', { token, body: score(TODAY, { solvedOn: '2026-12-03' }) })
    expect(reply.body.ranked).toBe(false)
  })

  test('a day more than one day from the server date is unranked but kept', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const old = await h.call('POST', '/v1/scores', { token, body: score('2026-11-29') })
    expect(old.status).toBe(201)
    expect(old.body).toEqual({ ranked: false, rank: null, total: null, best: 402 })
    const yesterday = await h.call('POST', '/v1/scores', { token, body: score('2026-12-01') })
    expect(yesterday.body.ranked).toBe(true)
    expect(h.db.query("SELECT ranked FROM scores WHERE date = '2026-11-29'").get()).toEqual({ ranked: 0 })
  })

  test('only the best ranked time per player and puzzle is kept', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const post = (overrides: Record<string, unknown>) => h.call('POST', '/v1/scores', { token, body: score(TODAY, overrides) })
    expect((await post({ seconds: 500 })).body.best).toBe(500)
    expect((await post({ seconds: 400, mistakes: 3 })).body.best).toBe(400)
    expect((await post({ seconds: 450 })).body.best).toBe(400)
    expect((await post({ seconds: 400, mistakes: 1 })).body).toEqual({ ranked: true, rank: 1, total: 1, best: 400 })
    // An unranked attempt does not touch the ranked best.
    expect((await post({ seconds: 100, hints: 2 })).body).toEqual({ ranked: false, rank: null, total: null, best: 100 })
    const rows = h.db.query('SELECT ranked, seconds, mistakes FROM scores ORDER BY ranked').all()
    expect(rows).toEqual([
      { ranked: 0, seconds: 100, mistakes: 0 },
      { ranked: 1, seconds: 400, mistakes: 1 },
    ])
    const board = await h.call('GET', `/v1/leaderboards/${TODAY}/medium`, { token })
    expect(board.body.entries.map((entry: { seconds: number }) => entry.seconds)).toEqual([400])
  })

  test('rank and total come from the global board', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('POST', '/v1/scores', { token: bob.token, body: score(TODAY, { seconds: 200 }) })
    const reply = await h.call('POST', '/v1/scores', { token: ada.token, body: score(TODAY, { seconds: 300 }) })
    expect(reply.body).toEqual({ ranked: true, rank: 2, total: 2, best: 300 })
  })
})
