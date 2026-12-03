import { describe, expect, test } from 'bun:test'
import { hashToken, SESSION_TTL_MS } from '../src/sessions.ts'
import { DAY, expectError, HOUR, MINUTE, PASSWORD, setup } from './helpers.ts'

describe('register', () => {
  test('creates an account and returns a token and default profile', async () => {
    const h = setup()
    const reply = await h.call('POST', '/v1/auth/register', { body: { username: 'Ada', password: PASSWORD } })
    expect(reply.status).toBe(201)
    expect(reply.body.token).toMatch(/^[A-Za-z0-9_-]{43}$/)
    expect(reply.body.profile).toEqual({
      username: 'ada',
      avatar: { sticker: 'pencil', color: 'tangerine', frame: 'none', imageVersion: null },
      title: null,
      showcase: [],
      tint: 'tangerine',
      banner: 'wash',
      bio: null,
      stats: {
        solved: 0,
        streak: 0,
        longestStreak: 0,
        best: { easy: null, medium: null, hard: null },
        trophies: 0,
        stickers: 0,
      },
      joined: '2026-12-02',
    })
  })

  test('stores only the token hash and an argon2id password hash', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const session = h.db.query<{ token_hash: string }, []>('SELECT token_hash FROM sessions').get()
    expect(session?.token_hash).toBe(hashToken(token))
    expect(session?.token_hash).not.toContain(token)
    const user = h.db.query<{ password_hash: string }, []>('SELECT password_hash FROM users').get()
    expect(user?.password_hash).toStartWith('$argon2id$')
    expect(user?.password_hash).not.toContain(PASSWORD)
  })

  test('usernames are unique case-insensitively', async () => {
    const h = setup()
    await h.register('ada')
    const reply = await h.call('POST', '/v1/auth/register', { body: { username: 'ADA', password: PASSWORD } })
    expectError(reply, 409, 'username_taken')
  })

  test('invalid and reserved usernames are refused', async () => {
    const h = setup()
    for (const username of ['ab', '.ada', 'admin', 'xfuckx', 'with space', 42]) {
      const reply = await h.call('POST', '/v1/auth/register', {
        body: { username, password: PASSWORD },
        ip: h.freshIp(),
      })
      expectError(reply, 400, 'invalid_username')
    }
  })

  test('names containing a reserved word are refused, but existing accounts still sign in', async () => {
    const h = setup()
    for (const username of ['quod_team', 'quod.support', 'admin1']) {
      expectError(await h.call('POST', '/v1/auth/register', { body: { username, password: PASSWORD }, ip: h.freshIp() }), 400, 'invalid_username')
    }
    const hash = await Bun.password.hash(PASSWORD, { algorithm: 'argon2id', memoryCost: 1024, timeCost: 1 })
    h.db
      .query(
        `INSERT INTO users (username, password_hash, joined, created_at, avatar_sticker, avatar_color, showcase, tint, stats)
         VALUES ('admin1', ?, '2026-12-01', 0, 'pencil', 'tangerine', '[]', 'tangerine', ?)`,
      )
      .run(hash, JSON.stringify({ solved: 0, streak: 0, longestStreak: 0, best: { easy: null, medium: null, hard: null }, trophies: 0, stickers: 0 }))
    expect((await h.login('admin1')).status).toBe(200)
  })

  test('weak passwords are refused', async () => {
    const h = setup()
    for (const password of ['short', 'x'.repeat(129), undefined]) {
      const reply = await h.call('POST', '/v1/auth/register', {
        body: { username: 'ada', password },
        ip: h.freshIp(),
      })
      expectError(reply, 400, 'weak_password')
    }
  })
})

describe('login and logout', () => {
  test('logs in case-insensitively and the token works', async () => {
    const h = setup()
    await h.register('ada')
    const reply = await h.login('ADA')
    expect(reply.status).toBe(200)
    expect(reply.body.profile.username).toBe('ada')
    const me = await h.call('GET', '/v1/me', { token: reply.body.token })
    expect(me.status).toBe(200)
  })

  test('wrong password and unknown user look the same', async () => {
    const h = setup()
    await h.register('ada')
    expectError(await h.login('ada', 'wrong password'), 401, 'invalid_credentials')
    expectError(await h.login('nobody', PASSWORD), 401, 'invalid_credentials')
    expectError(await h.login('!!', PASSWORD), 401, 'invalid_credentials')
  })

  test('missing fields are a bad request', async () => {
    const h = setup()
    expectError(await h.call('POST', '/v1/auth/login', { body: { username: 'ada' } }), 400, 'bad_request')
  })

  test('logout revokes only this token', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const other = (await h.login('ada')).body.token
    const out = await h.call('POST', '/v1/auth/logout', { token })
    expect(out.status).toBe(204)
    expect(out.text).toBe('')
    expectError(await h.call('GET', '/v1/me', { token }), 401, 'unauthorized')
    expect((await h.call('GET', '/v1/me', { token: other })).status).toBe(200)
  })

  test('missing, malformed and unknown tokens are unauthorized', async () => {
    const h = setup()
    expectError(await h.call('GET', '/v1/me'), 401, 'unauthorized')
    expectError(await h.call('GET', '/v1/me', { token: 'short' }), 401, 'unauthorized')
    expectError(await h.call('GET', '/v1/me', { token: 'A'.repeat(43) }), 401, 'unauthorized')
    expectError(
      await h.call('GET', '/v1/me', { headers: { Authorization: `Basic ${'A'.repeat(43)}` } }),
      401,
      'unauthorized',
    )
  })
})

describe('password change', () => {
  test('changes the password and revokes every other token', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const other = (await h.login('ada')).body.token
    const reply = await h.call('POST', '/v1/auth/password', {
      token,
      body: { currentPassword: PASSWORD, newPassword: 'a brand new secret' },
    })
    expect(reply.status).toBe(204)
    expect((await h.call('GET', '/v1/me', { token })).status).toBe(200)
    expectError(await h.call('GET', '/v1/me', { token: other }), 401, 'unauthorized')
    expectError(await h.login('ada', PASSWORD), 401, 'invalid_credentials')
    expect((await h.login('ada', 'a brand new secret')).status).toBe(200)
  })

  test('needs the current password', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('POST', '/v1/auth/password', {
      token,
      body: { currentPassword: 'not it at all', newPassword: 'a brand new secret' },
    })
    expectError(reply, 401, 'invalid_credentials')
    expect((await h.login('ada', PASSWORD)).status).toBe(200)
  })

  test('refuses a weak new password', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const reply = await h.call('POST', '/v1/auth/password', {
      token,
      body: { currentPassword: PASSWORD, newPassword: 'short' },
    })
    expectError(reply, 400, 'weak_password')
  })

  test('requires a token', async () => {
    const h = setup()
    const reply = await h.call('POST', '/v1/auth/password', {
      body: { currentPassword: PASSWORD, newPassword: 'a brand new secret' },
    })
    expectError(reply, 401, 'unauthorized')
  })
})

describe('session lifetime', () => {
  const refreshedAt = (h: ReturnType<typeof setup>) =>
    h.db.query<{ refreshed_at: number; expires_at: number }, []>('SELECT refreshed_at, expires_at FROM sessions').get()

  test('a token expires 180 days after last use', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    h.advance(SESSION_TTL_MS - MINUTE)
    expect((await h.call('GET', '/v1/me', { token })).status).toBe(200)
    // That use slid the expiry forward, so it survives another 179 days.
    h.advance(179 * DAY)
    expect((await h.call('GET', '/v1/me', { token })).status).toBe(200)
    h.advance(SESSION_TTL_MS)
    expectError(await h.call('GET', '/v1/me', { token }), 401, 'unauthorized')
    expect(h.db.query('SELECT 1 FROM sessions').get()).toBeNull()
  })

  test('refreshes at most once an hour', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const created = refreshedAt(h)
    h.advance(30 * MINUTE)
    await h.call('GET', '/v1/me', { token })
    expect(refreshedAt(h)).toEqual(created)
    h.advance(31 * MINUTE)
    await h.call('GET', '/v1/me', { token })
    const later = refreshedAt(h)
    expect(later?.refreshed_at).toBe(h.now())
    expect(later?.expires_at).toBe(h.now() + SESSION_TTL_MS)
    h.advance(HOUR - 1)
    await h.call('GET', '/v1/me', { token })
    expect(refreshedAt(h)).toEqual(later)
  })
})
