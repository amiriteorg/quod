/**
 * What moderation changes for other players. The operator acts through src/tools/admin.ts (see
 * admin.test.ts); here the database is set directly, the way that tool leaves it.
 */

import { describe, expect, test } from 'bun:test'
import { reconcileUserStats } from '../src/stats.ts'
import { DAY, MINUTE, score, setup, type Harness } from './helpers.ts'

const TODAY = '2026-12-02'
const BOARD = `/v1/leaderboards/${TODAY}/medium`
const PUBLIC_BOARD = `/v1/public/leaderboards/${TODAY}/medium`

function idOf(h: Harness, username: string): number {
  const row = h.db.query<{ id: number }, [string]>('SELECT id FROM users WHERE username = ?').get(username)
  if (!row) throw new Error(`no user ${username}`)
  return row.id
}

/** Hide one of a player's scores and recompute their verified stats, as `admin.ts hide-score` does. */
function hideScore(h: Harness, username: string, date: string, difficulty = 'medium', ranked = 1): void {
  const id = idOf(h, username)
  const hidden = h.db
    .query('UPDATE scores SET hidden_at = ? WHERE user_id = ? AND date = ? AND difficulty = ? AND ranked = ?')
    .run(h.now(), id, date, difficulty, ranked)
  if (hidden.changes !== 1) throw new Error('no such score')
  reconcileUserStats(h.db, id, h.now())
}

async function submit(h: Harness, token: string, seconds: number, overrides: Record<string, unknown> = {}) {
  const date = typeof overrides.date === 'string' ? overrides.date : TODAY
  const reply = await h.call('POST', '/v1/scores', { token, body: score(date, { seconds, ...overrides }) })
  if (reply.status !== 201) throw new Error(reply.text)
  h.advance(MINUTE)
  return reply.body
}

const usernames = (entries: { username: string }[]) => entries.map((entry) => entry.username)
const ranks = (entries: { rank: number }[]) => entries.map((entry) => entry.rank)

describe('hidden scores', () => {
  test('leave the global, friends and public boards, and the ranks close up', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const cyd = await h.register('cyd')
    for (const name of ['ada', 'bob']) {
      await h.call('POST', `/v1/friends/${name}`, { token: cyd.token })
      await h.call('POST', '/v1/friends/cyd', { token: name === 'ada' ? ada.token : bob.token })
    }
    await submit(h, ada.token, 300)
    await submit(h, bob.token, 402)
    await submit(h, cyd.token, 500)
    hideScore(h, 'ada', TODAY)

    for (const scope of ['global', 'friends']) {
      const board = (await h.call('GET', `${BOARD}?scope=${scope}`, { token: cyd.token })).body
      expect(board.total).toBe(2)
      expect(usernames(board.entries)).toEqual(['bob', 'cyd'])
      expect(ranks(board.entries)).toEqual([1, 2])
      expect(board.me).toMatchObject({ rank: 2, username: 'cyd' })
    }
    // Hidden from its owner too.
    const own = (await h.call('GET', BOARD, { token: ada.token })).body
    expect(usernames(own.entries)).toEqual(['bob', 'cyd'])
    expect(own.me).toBeNull()

    const pub = (await h.call('GET', PUBLIC_BOARD)).body
    expect(pub.total).toBe(2)
    expect(usernames(pub.entries)).toEqual(['bob', 'cyd'])
    expect(ranks(pub.entries)).toEqual([1, 2])
  })

  test('do not count toward rank or total on submit, and stay hidden when the player beats them', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await submit(h, ada.token, 300)
    await submit(h, bob.token, 402)
    hideScore(h, 'ada', TODAY)

    const dee = await h.register('dee')
    expect(await submit(h, dee.token, 350)).toEqual({ ranked: true, rank: 1, total: 2, best: 350 })
    // A faster time replaces the hidden row's time but not its hidden state.
    expect(await submit(h, ada.token, 250)).toEqual({ ranked: true, rank: null, total: 2, best: 250 })
    expect(usernames((await h.call('GET', PUBLIC_BOARD)).body.entries)).toEqual(['dee', 'bob'])
  })

  test('stop counting toward verified stats and streaks', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await submit(h, ada.token, 300, { date: '2026-12-02' })
    h.advance(DAY)
    await submit(h, ada.token, 200, { date: '2026-12-03' })
    h.advance(DAY)
    await submit(h, ada.token, 400, { date: '2026-12-04' })
    await submit(h, bob.token, 500, { date: '2026-12-04' })
    await submit(h, bob.token, 100, { date: '2026-12-04', difficulty: 'easy' })

    const players = async () => (await h.call('GET', '/v1/public/players')).body.players
    expect(usernames(await players())).toEqual(['ada', 'bob'])
    expect((await players())[0].stats).toMatchObject({ solved: 3, streak: 3, longestStreak: 3, best: { medium: 200 } })

    hideScore(h, 'ada', '2026-12-03')
    hideScore(h, 'ada', '2026-12-04')
    const [first, second] = await players()
    expect(first.username).toBe('bob')
    expect(second).toMatchObject({ username: 'ada', stats: { solved: 1, streak: 0, longestStreak: 1, best: { medium: 300 } } })
  })
})
