import { describe, expect, test } from 'bun:test'
import { expectError, PASSWORD, score, setup } from './helpers.ts'

const STATS = {
  solved: 42,
  streak: 6,
  longestStreak: 11,
  best: { easy: 151, medium: 402, hard: null },
  trophies: 9,
  stickers: 7,
}

describe('GET /me', () => {
  test('returns the profile and who I blocked', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    await h.register('cyd')
    await h.call('POST', '/v1/blocks/cyd', { token: ada.token })
    await h.call('POST', '/v1/blocks/bob', { token: ada.token })
    const reply = await h.call('GET', '/v1/me', { token: ada.token })
    expect(reply.status).toBe(200)
    expect(reply.body.profile.username).toBe('ada')
    expect(reply.body.blocked).toEqual(['bob', 'cyd'])
  })
})

describe('PATCH /me/profile', () => {
  test('updates any subset of fields', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('PATCH', '/v1/me/profile', {
      token,
      body: { avatar: { sticker: 'flame', color: 'ocean' }, title: 'purist', showcase: ['flame', 'crown'], tint: 'ocean' },
    })
    expect(reply.status).toBe(200)
    expect(reply.body.profile).toMatchObject({
      avatar: { sticker: 'flame', color: 'ocean' },
      title: 'purist',
      showcase: ['flame', 'crown'],
      tint: 'ocean',
    })
    const cleared = await h.call('PATCH', '/v1/me/profile', { token, body: { title: null } })
    expect(cleared.body.profile.title).toBeNull()
    expect(cleared.body.profile.tint).toBe('ocean')
    const unchanged = await h.call('PATCH', '/v1/me/profile', { token, body: {} })
    expect(unchanged.body.profile).toEqual(cleared.body.profile)
  })

  test('refuses bad ids and more than 3 showcase stickers', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const bad = [
      { tint: 'Ocean' },
      { tint: 'x'.repeat(33) },
      { title: 'has space' },
      { avatar: { sticker: 'flame' } },
      { avatar: 'flame' },
      { showcase: ['a', 'b', 'c', 'd'] },
      { showcase: 'flame' },
      { showcase: ['ok', 'NOT'] },
    ]
    for (const body of bad) expectError(await h.call('PATCH', '/v1/me/profile', { token, body }), 400, 'invalid_profile')
    const me = await h.call('GET', '/v1/me', { token })
    expect(me.body.profile.tint).toBe('tangerine')
  })
})

describe('PUT /me/stats', () => {
  test('stores the reported stats', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('PUT', '/v1/me/stats', { token, body: { ...STATS, unknown: true } })
    expect(reply.status).toBe(204)
    const me = await h.call('GET', '/v1/me', { token })
    expect(me.body.profile.stats).toEqual(STATS)
  })

  test('refuses malformed stats', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('PUT', '/v1/me/stats', { token, body: { ...STATS, solved: -1 } }), 400, 'bad_request')
    expectError(await h.call('PUT', '/v1/me/stats', { token, body: { ...STATS, best: null } }), 400, 'bad_request')
  })
})

describe('DELETE /me', () => {
  test('requires the right password', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('DELETE', '/v1/me', { token, body: { password: 'not my password' } }), 401, 'invalid_credentials')
    expectError(await h.call('DELETE', '/v1/me', { token }), 400, 'bad_request')
    expect((await h.call('GET', '/v1/me', { token })).status).toBe(200)
  })

  test('deletes the account and everything filed by it', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.register('cyd')
    const second = (await h.login('ada')).body.token
    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02') })
    await h.call('POST', '/v1/scores', { token: ada.token, body: score('2026-12-02', { hints: 1 }) })
    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    await h.call('POST', '/v1/friends/cyd', { token: ada.token })
    await h.call('POST', '/v1/blocks/cyd', { token: bob.token })
    await h.call('POST', '/v1/blocks/bob', { token: ada.token })
    await h.call('POST', '/v1/reports', { token: ada.token, body: { username: 'cyd', reason: 'spam' } })
    await h.call('POST', '/v1/reports', { token: bob.token, body: { username: 'ada', reason: 'rude' } })

    const id = h.db.query<{ id: number }, []>("SELECT id FROM users WHERE username = 'ada'").get()?.id ?? -1
    const count = (sql: string) => h.db.query<{ n: number }, [number]>(sql).get(id)?.n ?? -1
    expect(count('SELECT COUNT(*) AS n FROM sessions WHERE user_id = ?')).toBe(2)

    const reply = await h.call('DELETE', '/v1/me', { token: ada.token, body: { password: PASSWORD } })
    expect(reply.status).toBe(204)

    expect(count('SELECT COUNT(*) AS n FROM users WHERE id = ?')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM sessions WHERE user_id = ?')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM scores WHERE user_id = ?')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM friendships WHERE user_id = ?1 OR friend_id = ?1')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM friend_requests WHERE from_id = ?1 OR to_id = ?1')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM blocks WHERE blocker_id = ?1 OR blocked_id = ?1')).toBe(0)
    expect(count('SELECT COUNT(*) AS n FROM reports WHERE reporter_id = ?')).toBe(0)
    // Other players' data stays; a report about the deleted user keeps its text for the operator.
    expect(h.db.query('SELECT COUNT(*) AS n FROM blocks').get()).toEqual({ n: 1 })
    expect(h.db.query('SELECT reported_id, reported_username, reason FROM reports').all()).toEqual([
      { reported_id: null, reported_username: 'ada', reason: 'rude' },
    ])

    expectError(await h.call('GET', '/v1/me', { token: ada.token }), 401, 'unauthorized')
    expectError(await h.call('GET', '/v1/me', { token: second }), 401, 'unauthorized')
    expectError(await h.call('GET', '/v1/users/ada', { token: bob.token }), 404, 'not_found')
    // The name is free again.
    expect((await h.call('POST', '/v1/auth/register', { body: { username: 'ada', password: PASSWORD }, ip: h.freshIp() })).status).toBe(201)
  })
})
