import { describe, expect, test } from 'bun:test'
import { expectError, PASSWORD, score, setup } from './helpers.ts'
import { REAL_JPEG } from './images.ts'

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
      body: {
        avatar: { sticker: 'flame', color: 'ocean', frame: 'gold' },
        title: 'purist',
        showcase: ['flame', 'crown'],
        tint: 'ocean',
        banner: 'aurora',
        bio: 'No hints,\never.  ',
      },
    })
    expect(reply.status).toBe(200)
    expect(reply.body.profile).toMatchObject({
      avatar: { sticker: 'flame', color: 'ocean', frame: 'gold', imageVersion: null },
      title: 'purist',
      showcase: ['flame', 'crown'],
      tint: 'ocean',
      banner: 'aurora',
      bio: 'No hints, ever.',
    })
    const cleared = await h.call('PATCH', '/v1/me/profile', { token, body: { title: null, bio: '   ' } })
    expect(cleared.body.profile.title).toBeNull()
    expect(cleared.body.profile.bio).toBeNull()
    expect(cleared.body.profile.tint).toBe('ocean')
    expect(cleared.body.profile.banner).toBe('aurora')
    expect(cleared.body.profile.avatar.frame).toBe('gold')
    const unchanged = await h.call('PATCH', '/v1/me/profile', { token, body: {} })
    expect(unchanged.body.profile).toEqual(cleared.body.profile)
  })

  test('strips control and format characters from the bio, keeps emoji joiners, and stores NFC', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const bio = '\u202eflipped\u001b[0m caf\u0065\u0301\u200b \u{1F469}\u200d\u{1F4BB}'
    const reply = await h.call('PATCH', '/v1/me/profile', { token, body: { bio } })
    expect(reply.status).toBe(200)
    expect(reply.body.profile.bio).toBe('flipped[0m caf\u00e9 \u{1F469}\u200d\u{1F4BB}')
    const cleared = await h.call('PATCH', '/v1/me/profile', { token, body: { bio: '\u202e\u2066\u0000' } })
    expect(cleared.body.profile.bio).toBeNull()
  })

  test('refuses bad ids, overly long bio and more than 3 showcase stickers', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const bad = [
      { tint: 'Ocean' },
      { tint: 'x'.repeat(33) },
      { title: 'has space' },
      { banner: 'Bad Banner' },
      { bio: 'a'.repeat(81) },
      { bio: 'what the fuck' },
      { bio: 42 },
      { avatar: { sticker: 'flame' } },
      { avatar: { sticker: 'flame', color: 'ocean', frame: 'BAD' } },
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

const AVATAR = REAL_JPEG

describe('PUT/DELETE /me/avatar & GET /users/:username/avatar', () => {

  test('uploads, serves with immutable cache for versioned URL, and deletes an avatar', async () => {
    const h = setup()
    const { token } = await h.register('ada')

    const missing = await h.app(new Request('http://test/v1/users/ada/avatar'))
    expect(missing.status).toBe(404)

    const upload = await h.app(
      new Request('http://test/v1/me/avatar', {
        method: 'PUT',
        headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'image/jpeg' },
        body: AVATAR,
      }),
    )
    expect(upload.status).toBe(200)
    const uploaded = (await upload.json()) as { profile: { avatar: { imageVersion: string | null } } }
    const version = uploaded.profile.avatar.imageVersion
    expect(typeof version).toBe('string')
    expect((version ?? '').length).toBeGreaterThan(4)

    const fetched = await h.app(new Request(`http://test/v1/users/ada/avatar?v=${version}`))
    expect(fetched.status).toBe(200)
    expect(fetched.headers.get('content-type')).toBe('image/jpeg')
    expect(fetched.headers.get('cache-control')).toContain('immutable')
    expect(new Uint8Array(await fetched.arrayBuffer())).toEqual(AVATAR)

    const removed = await h.call('DELETE', '/v1/me/avatar', { token })
    expect(removed.status).toBe(200)
    expect(removed.body.profile.avatar.imageVersion).toBeNull()

    const gone = await h.app(new Request('http://test/v1/users/ada/avatar'))
    expect(gone.status).toBe(404)
  })

  test('an upload whose account was deleted meanwhile is unauthorized, not a server error', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    h.db.run('PRAGMA foreign_keys = OFF')
    h.db.run("DELETE FROM users WHERE username = 'ada'")
    h.db.run('PRAGMA foreign_keys = ON')
    const upload = await h.app(new Request('http://test/v1/me/avatar', { method: 'PUT', headers: { Authorization: `Bearer ${token}` }, body: AVATAR }))
    expect(upload.status).toBe(401)
    expect(h.db.query('SELECT COUNT(*) AS n FROM avatars').get()).toEqual({ n: 0 })
  })

  test('rejects non-image payloads and oversized uploads', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const notImage = await h.app(
      new Request('http://test/v1/me/avatar', {
        method: 'PUT',
        headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'image/jpeg' },
        body: new TextEncoder().encode('<html>not a jpeg at all</html>'),
      }),
    )
    expect(notImage.status).toBe(400)

    const huge = new Uint8Array(260 * 1024)
    huge.set([0xff, 0xd8, 0xff, 0xe0])
    const tooBig = await h.app(
      new Request('http://test/v1/me/avatar', {
        method: 'PUT',
        headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'image/jpeg' },
        body: huge,
      }),
    )
    expect(tooBig.status).toBe(413)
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

  test('refuses a current streak longer than the longest', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('PUT', '/v1/me/stats', { token, body: { ...STATS, streak: 12, longestStreak: 11 } }), 400, 'bad_request')
    expect((await h.call('PUT', '/v1/me/stats', { token, body: { ...STATS, streak: 11, longestStreak: 11 } })).status).toBe(204)
  })

  test('clamps impossible values: bests to the time floor, streaks to the archive, solves to the account age', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const body = { solved: 10_000_000, streak: 10_000_000, longestStreak: 10_000_000, best: { easy: 0, medium: 5, hard: null }, trophies: 9, stickers: 7 }
    expect((await h.call('PUT', '/v1/me/stats', { token, body })).status).toBe(204)
    // 2024-01-01 (the first archive day) to tomorrow, 2026-12-03, inclusive.
    const days = (Date.UTC(2026, 11, 3) - Date.UTC(2024, 0, 1)) / 86_400_000 + 1
    const stats = (await h.call('GET', '/v1/me', { token })).body.profile.stats
    expect(stats).toEqual({ solved: 500, streak: days, longestStreak: days, best: { easy: 16, medium: 22, hard: null }, trophies: 9, stickers: 7 })
    h.advance(24 * 60 * 60_000)
    await h.call('PUT', '/v1/me/stats', { token, body })
    expect((await h.call('GET', '/v1/me', { token })).body.profile.stats.solved).toBe(1000)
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

    const avatar = await h.app(
      new Request('http://test/v1/me/avatar', { method: 'PUT', headers: { Authorization: `Bearer ${ada.token}` }, body: AVATAR }),
    )
    expect(avatar.status).toBe(200)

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
    expect(count('SELECT COUNT(*) AS n FROM avatars WHERE user_id = ?')).toBe(0)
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
