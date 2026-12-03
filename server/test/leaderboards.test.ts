import { describe, expect, test } from 'bun:test'
import { expectError, MINUTE, score, setup, type Harness } from './helpers.ts'

const TODAY = '2026-12-02'
const BOARD = `/v1/leaderboards/${TODAY}/medium`

async function submit(h: Harness, token: string, seconds: number, mistakes = 0): Promise<void> {
  const reply = await h.call('POST', '/v1/scores', { token, body: score(TODAY, { seconds, mistakes }) })
  if (reply.status !== 201) throw new Error(reply.text)
  h.advance(MINUTE)
}

const usernames = (entries: { username: string }[]) => entries.map((entry) => entry.username)

describe('leaderboards', () => {
  test('ordered by seconds, then mistakes, then earliest submission', async () => {
    const h = setup()
    const players: Record<string, string> = {}
    for (const name of ['ada', 'bob', 'cyd', 'dee', 'eve']) players[name] = (await h.register(name)).token
    await submit(h, players.dee ?? '', 300, 0)
    await submit(h, players.bob ?? '', 300, 2)
    await submit(h, players.eve ?? '', 250, 5)
    await submit(h, players.cyd ?? '', 300, 0)
    await submit(h, players.ada ?? '', 301, 0)

    const reply = await h.call('GET', BOARD, { token: players.ada })
    expect(reply.status).toBe(200)
    expect(reply.body.date).toBe(TODAY)
    expect(reply.body.difficulty).toBe('medium')
    expect(reply.body.scope).toBe('global')
    expect(reply.body.total).toBe(5)
    expect(usernames(reply.body.entries)).toEqual(['eve', 'dee', 'cyd', 'bob', 'ada'])
    expect(reply.body.entries.map((entry: { rank: number }) => entry.rank)).toEqual([1, 2, 3, 4, 5])
    expect(reply.body.entries[0]).toEqual({
      rank: 1,
      username: 'eve',
      avatar: { sticker: 'pencil', color: 'tangerine', frame: 'none', imageVersion: null },
      title: null,
      tint: 'tangerine',
      seconds: 250,
      mistakes: 5,
    })
    expect(reply.body.me).toEqual({ ...reply.body.entries[4] })
  })

  test('me is correct when outside the limit, and null without a ranked score', async () => {
    const h = setup()
    const tokens: string[] = []
    for (const name of ['ada', 'bob', 'cyd', 'dee']) tokens.push((await h.register(name)).token)
    for (const [index, token] of tokens.entries()) await submit(h, token, 100 + index * 10)
    const reply = await h.call('GET', `${BOARD}?limit=2`, { token: tokens[3] })
    expect(usernames(reply.body.entries)).toEqual(['ada', 'bob'])
    expect(reply.body.total).toBe(4)
    expect(reply.body.me).toMatchObject({ rank: 4, username: 'dee', seconds: 130 })

    const outsider = await h.register('eve')
    await h.call('POST', '/v1/scores', { token: outsider.token, body: score(TODAY, { hints: 1 }) })
    expect((await h.call('GET', BOARD, { token: outsider.token })).body.me).toBeNull()
  })

  test('friends scope includes me and my friends only', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const cyd = await h.register('cyd')
    const dee = await h.register('dee')
    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    await h.call('POST', '/v1/friends/dee', { token: ada.token })
    await submit(h, cyd.token, 100)
    await submit(h, bob.token, 200)
    await submit(h, ada.token, 300)
    await submit(h, dee.token, 50)

    const reply = await h.call('GET', `${BOARD}?scope=friends`, { token: ada.token })
    expect(reply.body.scope).toBe('friends')
    expect(usernames(reply.body.entries)).toEqual(['bob', 'ada'])
    expect(reply.body.total).toBe(2)
    expect(reply.body.me).toMatchObject({ rank: 2, username: 'ada' })
  })

  test('blocks in either direction are left out, ranks follow the visible board', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const cyd = await h.register('cyd')
    await h.register('dee')
    await submit(h, bob.token, 100)
    await submit(h, cyd.token, 200)
    await submit(h, ada.token, 300)
    await h.call('POST', '/v1/blocks/bob', { token: ada.token })
    await h.call('POST', '/v1/blocks/ada', { token: cyd.token })

    const reply = await h.call('GET', BOARD, { token: ada.token })
    expect(usernames(reply.body.entries)).toEqual(['ada'])
    expect(reply.body.total).toBe(1)
    expect(reply.body.me.rank).toBe(1)
    const bobView = await h.call('GET', BOARD, { token: bob.token })
    expect(usernames(bobView.body.entries)).toEqual(['bob', 'cyd'])
  })

  test('an empty board', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('GET', '/v1/leaderboards/2026-11-01/hard', { token })
    expect(reply.body).toEqual({ date: '2026-11-01', difficulty: 'hard', scope: 'global', total: 0, entries: [], me: null })
  })

  test('validates the path and query', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('GET', '/v1/leaderboards/2026-02-30/medium', { token }), 400, 'bad_request')
    expectError(await h.call('GET', '/v1/leaderboards/2026-12-02/expert', { token }), 400, 'bad_request')
    expectError(await h.call('GET', `${BOARD}?scope=world`, { token }), 400, 'bad_request')
    expectError(await h.call('GET', `${BOARD}?limit=ten`, { token }), 400, 'bad_request')
    expect((await h.call('GET', `${BOARD}?limit=0`, { token })).status).toBe(200)
    expect((await h.call('GET', `${BOARD}?limit=1000`, { token })).status).toBe(200)
    expectError(await h.call('GET', BOARD), 401, 'unauthorized')
  })

  test('limit is clamped to 100', async () => {
    const h = setup()
    const tokens: string[] = []
    for (let i = 0; i < 101; i++) tokens.push((await h.register(`p${String(i).padStart(3, '0')}`)).token)
    for (const token of tokens) {
      const reply = await h.call('POST', '/v1/scores', { token, body: score(TODAY, { seconds: 100 }) })
      expect(reply.status).toBe(201)
    }
    const reply = await h.call('GET', `${BOARD}?limit=1000`, { token: tokens[0] })
    expect(reply.body.entries).toHaveLength(100)
    expect(reply.body.total).toBe(101)
  })

  test('public leaderboard and players endpoints work without auth', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('PUT', '/v1/me/stats', {
      token: ada.token,
      body: { solved: 12, streak: 4, longestStreak: 4, best: { easy: 80, medium: 190, hard: null }, trophies: 3, stickers: 5 },
    })
    await submit(h, bob.token, 180, 0)

    const pubBoard = await h.call('GET', '/v1/public/leaderboards/today/medium')
    expect(pubBoard.status).toBe(200)
    expect(pubBoard.body.date).toBe(TODAY)
    expect(pubBoard.body.total).toBe(1)
    expect(usernames(pubBoard.body.entries)).toEqual(['bob'])

    // Ranked by verified solves: bob's daily outranks ada's self-reported 12.
    const pubPlayers = await h.call('GET', '/v1/public/players')
    expect(pubPlayers.status).toBe(200)
    expect(pubPlayers.body.total).toBe(2)
    expect(pubPlayers.body.players.map((p: { username: string }) => p.username)).toEqual(['bob', 'ada'])
  })

  test('public players are ranked by, and show, only stats the server verified', async () => {
    const h = setup()
    const honest = await h.register('honest')
    const cheat = await h.register('cheater')
    await submit(h, honest.token, 600)
    const inflated = { solved: 10_000_000, streak: 10_000_000, longestStreak: 10_000_000, best: { easy: 0, medium: 0, hard: 0 }, trophies: 99, stickers: 99 }
    expect((await h.call('PUT', '/v1/me/stats', { token: cheat.token, body: inflated })).status).toBe(204)

    const reply = await h.call('GET', '/v1/public/players')
    expect(reply.body.players.map((p: { username: string }) => p.username)).toEqual(['honest', 'cheater'])
    const [first, second] = reply.body.players
    expect(first.stats).toEqual({
      solved: 1,
      streak: 1,
      longestStreak: 1,
      best: { easy: null, medium: 600, hard: null },
      trophies: 0,
      stickers: 0,
    })
    expect(second.stats).toEqual({
      solved: 0,
      streak: 0,
      longestStreak: 0,
      best: { easy: null, medium: null, hard: null },
      trophies: 0,
      stickers: 0,
    })
    // Same shape as any profile.
    expect(Object.keys(first).sort()).toEqual(['avatar', 'banner', 'bio', 'joined', 'showcase', 'stats', 'tint', 'title', 'username'])
  })

  test('a public streak ends once a day is missed', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    await submit(h, token, 600)
    const streak = async () => (await h.call('GET', '/v1/public/players')).body.players[0].stats.streak
    expect(await streak()).toBe(1)
    h.advance(36 * 60 * MINUTE)
    expect(await streak()).toBe(1)
    h.advance(12 * 60 * MINUTE)
    expect(await streak()).toBe(0)
  })
})
