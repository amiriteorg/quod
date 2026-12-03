import { describe, expect, test } from 'bun:test'
import { createApp } from '../src/app.ts'
import { openDatabase } from '../src/db.ts'
import { streakFromDays } from '../src/stats.ts'
import { DAY, HOUR, score, setup, START } from './helpers.ts'

describe('streakFromDays', () => {
  test('computes current and longest streaks including UTC+1 timezone day', () => {
    expect(streakFromDays([], 20_000)).toEqual({ current: 0, longest: 0 })
    // Consecutive ending today
    expect(streakFromDays([19_998, 19_999, 20_000], 20_000)).toEqual({ current: 3, longest: 3 })
    // Consecutive ending yesterday (still alive today)
    expect(streakFromDays([19_998, 19_999], 20_000)).toEqual({ current: 2, longest: 2 })
    // Missed yesterday: current drops to 0, longest kept
    expect(streakFromDays([19_996, 19_997, 19_998], 20_000)).toEqual({ current: 0, longest: 3 })
    // Player in UTC+12 already solved tomorrow's UTC date locally
    expect(streakFromDays([19_999, 20_000, 20_001], 20_000)).toEqual({ current: 3, longest: 3 })
    // Gap with earlier longer streak
    expect(streakFromDays([19_990, 19_991, 19_992, 19_993, 19_999, 20_000], 20_000)).toEqual({ current: 2, longest: 4 })
  })
})

describe('verified stats count only solves submitted while the day was current', () => {
  const STATS_BODY = { solved: 0, streak: 0, longestStreak: 0, best: { easy: null, medium: null, hard: null }, trophies: 0, stickers: 0 }

  test('back-submitting past dailies builds no verified streak or solve count', async () => {
    const h = setup()
    const { token } = await h.register('cheater')
    for (let day = 1; day <= 28; day++) {
      const date = `2026-11-${String(day).padStart(2, '0')}`
      expect((await h.call('POST', '/v1/scores', { token, body: score(date, { difficulty: 'easy', seconds: 60 }) })).status).toBe(201)
    }
    await h.call('PUT', '/v1/me/stats', { token, body: STATS_BODY })
    const stats = (await h.call('GET', '/v1/me', { token })).body.profile.stats
    expect({ solved: stats.solved, streak: stats.streak, longestStreak: stats.longestStreak }).toEqual({ solved: 0, streak: 0, longestStreak: 0 })
  })

  test('a solve the offline queue delivers up to 84 h after the date began still counts', async () => {
    // START is 2026-12-02T12:00Z, exactly 84 h after 2026-11-29T00:00Z.
    const h = setup()
    const { token } = await h.register('ada')
    await h.call('POST', '/v1/scores', { token, body: score('2026-11-29', { difficulty: 'easy', seconds: 60 }) })
    h.advance(1)
    await h.call('POST', '/v1/scores', { token, body: score('2026-11-28', { difficulty: 'easy', seconds: 60 }) })
    const stats = (await h.call('GET', '/v1/me', { token })).body.profile.stats
    expect({ solved: stats.solved, longestStreak: stats.longestStreak }).toEqual({ solved: 1, longestStreak: 1 })
  })
})

describe('server stats & streak reconciliation', () => {
  test('POST /scores immediately updates users.stats and public players without PUT /me/stats', async () => {
    const h = setup()
    const ada = await h.register('ada')

    const res = await h.call('POST', '/v1/scores', {
      token: ada.token,
      body: score('2026-12-02', { difficulty: 'easy', seconds: 145 }),
    })
    expect(res.status).toBe(201)

    const me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats).toEqual({
      solved: 1,
      streak: 1,
      longestStreak: 1,
      best: { easy: 145, medium: null, hard: null },
      trophies: 0,
      stickers: 0,
    })

    const pub = await h.call('GET', '/v1/public/players')
    expect(pub.status).toBe(200)
    expect(pub.body.players[0].username).toBe('ada')
    expect(pub.body.players[0].stats.solved).toBe(1)
    expect(pub.body.players[0].stats.streak).toBe(1)
    expect(pub.body.players[0].stats.best.easy).toBe(145)
  })

  test('multi-day solves build streak, multiple difficulties same day add solves not extra streak days', async () => {
    const h = setup()
    const ada = await h.register('ada')

    // Day 1: Easy + Medium
    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02', { difficulty: 'easy', seconds: 120 }) })
    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02', { difficulty: 'medium', seconds: 310 }) })

    let me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.solved).toBe(2)
    expect(me.body.profile.stats.streak).toBe(1)
    expect(me.body.profile.stats.longestStreak).toBe(1)

    // Day 2: Hard
    h.advance(DAY)
    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-03', { difficulty: 'hard', seconds: 540 }) })

    me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.solved).toBe(3)
    expect(me.body.profile.stats.streak).toBe(2)
    expect(me.body.profile.stats.longestStreak).toBe(2)
    expect(me.body.profile.stats.best).toEqual({ easy: 120, medium: 310, hard: 540 })

    // Day 3: Hinted solve on-day counts for solved + streak, does NOT overwrite best
    h.advance(DAY)
    await h.call('POST', '/v1/scores', {
      token: ada.token,
      body: score('2026-12-04', { difficulty: 'easy', seconds: 60, hints: 2 }),
    })

    me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.solved).toBe(4)
    expect(me.body.profile.stats.streak).toBe(3)
    expect(me.body.profile.stats.longestStreak).toBe(3)
    expect(me.body.profile.stats.best.easy).toBe(120)

    // An archive solve (submitted long after its date) counts towards bests, but not towards the
    // verified solve count or streak, which only count solves submitted while the day was current.
    await h.call('POST', '/v1/scores', {
      token: ada.token,
      body: score('2026-11-20', { difficulty: 'easy', seconds: 95, solvedOn: '2026-12-04' }),
    })

    me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.solved).toBe(4)
    expect(me.body.profile.stats.streak).toBe(3)
    expect(me.body.profile.stats.best.easy).toBe(95)
  })

  test('stale streaks decay to 0 after missing a full day (>= 2 UTC days and >= 48h)', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')

    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02', { difficulty: 'easy', seconds: 150 }) })
    await h.call('PUT', '/v1/me/stats', {
      token: bob.token,
      body: { solved: 5, streak: 4, longestStreak: 4, best: { easy: 100, medium: null, hard: null }, trophies: 1, stickers: 2 },
    })

    // 1 day later: streak is still alive
    h.advance(DAY)
    expect((await h.call('GET', '/v1/me', { token: ada.token })).body.profile.stats.streak).toBe(1)
    expect((await h.call('GET', '/v1/users/bob', { token: ada.token })).body.profile.stats.streak).toBe(4)

    // 47 hours after start (still within 48h buffer): streak still alive
    h.advance(23 * HOUR)
    expect((await h.call('GET', '/v1/me', { token: ada.token })).body.profile.stats.streak).toBe(1)

    // 48+ hours and 2 UTC days later: streak decays to 0 everywhere while solved & longestStreak stay intact
    h.advance(2 * HOUR)
    const me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.streak).toBe(0)
    expect(me.body.profile.stats.longestStreak).toBe(1)
    expect(me.body.profile.stats.solved).toBe(1)

    const bobPage = await h.call('GET', '/v1/users/bob', { token: ada.token })
    expect(bobPage.body.profile.stats.streak).toBe(0)
    expect(bobPage.body.profile.stats.longestStreak).toBe(4)

    const pub = await h.call('GET', '/v1/public/players')
    const pubBob = pub.body.players.find((p: { username: string }) => p.username === 'bob')
    const pubAda = pub.body.players.find((p: { username: string }) => p.username === 'ada')
    expect(pubBob.stats.streak).toBe(0)
    expect(pubAda.stats.streak).toBe(0)
  })

  test('PUT /me/stats merges with verified scores so a client cannot wipe daily solves or bests', async () => {
    const h = setup()
    const ada = await h.register('ada')

    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02', { difficulty: 'easy', seconds: 140 }) })

    // A fresh device pushes empty stats: verified score stats are preserved.
    await h.call('PUT', '/v1/me/stats', {
      token: ada.token,
      body: { solved: 0, streak: 0, longestStreak: 0, best: { easy: null, medium: null, hard: null }, trophies: 0, stickers: 0 },
    })
    let me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.solved).toBe(1)
    expect(me.body.profile.stats.streak).toBe(1)
    expect(me.body.profile.stats.longestStreak).toBe(1)
    expect(me.body.profile.stats.best.easy).toBe(140)

    // Pushing higher practice counts + faster practice best keeps the higher counts and faster time.
    await h.call('PUT', '/v1/me/stats', {
      token: ada.token,
      body: { solved: 12, streak: 1, longestStreak: 5, best: { easy: 110, medium: 290, hard: null }, trophies: 4, stickers: 6 },
    })
    me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats).toEqual({
      solved: 12,
      streak: 1,
      longestStreak: 5,
      best: { easy: 110, medium: 290, hard: null },
      trophies: 4,
      stickers: 6,
    })
  })

  test('PUT /me/stats takes a best the app leaves out as no best, as Swift encodes nil', async () => {
    const h = setup()
    const ada = await h.register('ada')
    // JSONEncoder drops a nil Int? key instead of writing null: {"best":{"easy":151}}.
    const reply = await h.call('PUT', '/v1/me/stats', {
      token: ada.token,
      body: { solved: 3, streak: 1, longestStreak: 2, best: { easy: 151 }, trophies: 1, stickers: 2 },
    })
    expect(reply.status).toBe(204)
    const me = await h.call('GET', '/v1/me', { token: ada.token })
    expect(me.body.profile.stats.best).toEqual({ easy: 151, medium: null, hard: null })
    // An empty best object is no bests at all; a present value must still be a whole count.
    expect((await h.call('PUT', '/v1/me/stats', { token: ada.token, body: { solved: 3, streak: 1, longestStreak: 2, best: {}, trophies: 1, stickers: 2 } })).status).toBe(204)
    const bad = await h.call('PUT', '/v1/me/stats', { token: ada.token, body: { solved: 3, streak: 1, longestStreak: 2, best: { easy: 'fast' }, trophies: 1, stickers: 2 } })
    expect(bad.status).toBe(400)
  })

  test('startup backfill reconciles existing scores when users.stats lagged at zero', async () => {
    const db = openDatabase(':memory:')
    const app1 = createApp({ db, now: () => START, log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })

    const reg = await app1(
      new Request('http://quod.test/v1/auth/register', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ username: 'frede', password: 'correct horse battery' }),
      }),
    )
    const { token } = (await reg.json()) as { token: string }

    await app1(
      new Request('http://quod.test/v1/scores', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        body: JSON.stringify(score('2026-12-02', { difficulty: 'easy', seconds: 569 })),
      }),
    )

    // Simulate a legacy DB state where users.stats was still all zeros before reconciliation existed.
    db.query("UPDATE users SET stats = ?, stats_updated_at = NULL WHERE username = 'frede'").run(
      JSON.stringify({ solved: 0, streak: 0, longestStreak: 0, best: { easy: null, medium: null, hard: null }, trophies: 0, stickers: 0 }),
    )

    // Booting a fresh app instance runs startup backfill.
    const app2 = createApp({ db, now: () => START, log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })
    const pub = await app2(new Request('http://quod.test/v1/public/players'))
    const body = (await pub.json()) as { players: Array<{ username: string; stats: Record<string, unknown> }> }
    expect(body.players[0]?.username).toBe('frede')
    expect(body.players[0]?.stats).toEqual({
      solved: 1,
      streak: 1,
      longestStreak: 1,
      best: { easy: 569, medium: null, hard: null },
      trophies: 0,
      stickers: 0,
    })
  })
})
