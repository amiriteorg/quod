import { describe, expect, test } from 'bun:test'
import { createApp } from '../src/app.ts'
import { openDatabase } from '../src/db.ts'
import { addressBucket, clientIp, createLimiter, parseTrustProxy } from '../src/ratelimit.ts'
import { expectError, MINUTE, PASSWORD, setup } from './helpers.ts'

describe('sliding window', () => {
  test('allows the limit, then reports when the oldest event leaves the window', () => {
    let clock = 0
    const limiter = createLimiter({ limit: 2, windowMs: 10_000, now: () => clock })
    expect(limiter.hit('k').ok).toBe(true)
    clock = 4_000
    expect(limiter.hit('k').ok).toBe(true)
    clock = 5_000
    expect(limiter.hit('k')).toEqual({ ok: false, retryAfter: 5 })
    clock = 10_001
    expect(limiter.hit('k').ok).toBe(true)
    expect(limiter.hit('other').ok).toBe(true)
  })

  test('check does not count, record does', () => {
    const limiter = createLimiter({ limit: 1, windowMs: 1_000, now: () => 0 })
    expect(limiter.check('k').ok).toBe(true)
    expect(limiter.check('k').ok).toBe(true)
    limiter.record('k')
    expect(limiter.check('k').ok).toBe(false)
    limiter.reset('k')
    expect(limiter.check('k').ok).toBe(true)
  })
})

describe('auth endpoints per IP', () => {
  test('10 per minute per IP, then 429 with Retry-After', async () => {
    const h = setup()
    for (let i = 0; i < 10; i++) {
      const reply = await h.call('POST', '/v1/auth/login', { body: { username: `user${i}`, password: PASSWORD } })
      expectError(reply, 401, 'invalid_credentials')
    }
    const limited = await h.call('POST', '/v1/auth/register', { body: { username: 'ada', password: PASSWORD } })
    expectError(limited, 429, 'rate_limited')
    expect(Number(limited.headers.get('Retry-After'))).toBeGreaterThanOrEqual(1)
    expect(Number(limited.headers.get('Retry-After'))).toBeLessThanOrEqual(60)
    // Another address is unaffected, and the window slides.
    expect((await h.call('POST', '/v1/auth/register', { body: { username: 'ada', password: PASSWORD }, ip: '192.0.2.99' })).status).toBe(201)
    h.advance(MINUTE)
    expectError(await h.call('POST', '/v1/auth/login', { body: { username: 'zed', password: PASSWORD } }), 401, 'invalid_credentials')
  })

  test('X-Forwarded-For is ignored unless the proxy is trusted', async () => {
    const h = setup({ trustProxy: 'none' })
    for (let i = 0; i < 10; i++) {
      await h.call('POST', '/v1/auth/login', { body: { username: 'ada', password: PASSWORD }, ip: `198.51.100.${i}` })
    }
    const reply = await h.call('POST', '/v1/auth/login', { body: { username: 'ada', password: PASSWORD }, ip: '198.51.100.200' })
    expectError(reply, 429, 'rate_limited')
  })

  test('behind Cloudflare, rotating X-Forwarded-For does not dodge the per-IP limit', async () => {
    const h = setup({ trustProxy: 'cloudflare' })
    const from = (i: number) => ({ ip: `10.0.${i}.1, 203.0.113.7`, headers: { 'CF-Connecting-IP': '203.0.113.7' } })
    for (let i = 0; i < 10; i++) {
      expectError(await h.call('POST', '/v1/auth/login', { body: { username: `user${i}`, password: PASSWORD }, ...from(i) }), 401, 'invalid_credentials')
    }
    expectError(await h.call('POST', '/v1/auth/login', { body: { username: 'zed', password: PASSWORD }, ...from(99) }), 429, 'rate_limited')
  })

  test('IPv6 clients share one bucket per /64', async () => {
    const h = setup({ trustProxy: 'cloudflare' })
    let n = 0
    const login = (address: string) =>
      h.call('POST', '/v1/auth/login', { body: { username: `user${n++}`, password: PASSWORD }, headers: { 'CF-Connecting-IP': address } })
    for (let i = 1; i <= 10; i++) expectError(await login(`2001:db8:1:2::${i.toString(16)}`), 401, 'invalid_credentials')
    expectError(await login('2001:db8:1:2:ffff:ffff:ffff:ffff'), 429, 'rate_limited')
    expectError(await login('2001:db8:1:3::1'), 401, 'invalid_credentials')
  })

  test('a missing or malformed CF-Connecting-IP falls back to the socket address', async () => {
    const h = setup({ trustProxy: 'cloudflare' })
    const server = { requestIP: () => ({ address: '172.18.0.2' }) }
    let n = 0
    const login = (cf: string | null) =>
      h.app(
        new Request('http://quod.test/v1/auth/login', {
          method: 'POST',
          headers: cf === null ? {} : { 'CF-Connecting-IP': cf },
          body: JSON.stringify({ username: `user${n++}`, password: PASSWORD }),
        }),
        server,
      )
    const forged = ['not-an-ip', '203.0.113.7, 198.51.100.1', '999.1.1.1', `${'1'.repeat(300)}`]
    for (let i = 0; i < 10; i++) expect((await login(i < forged.length ? (forged[i] ?? null) : null)).status).toBe(401)
    expect((await login('203.0.113.200')).status).toBe(401)
    expect((await login(null)).status).toBe(429)
  })

  test('clientIp reads the header the deployment trusts, and only a valid address', () => {
    const server = { requestIP: () => ({ address: '10.0.0.2' }) }
    const req = (headers: Record<string, string>) => new Request('http://x/', { headers })
    const spoofed = req({ 'X-Forwarded-For': ' 203.0.113.7 , 10.0.0.1', 'CF-Connecting-IP': ' 198.51.100.4 ' })
    expect(clientIp(spoofed, server, 'forwarded')).toBe('203.0.113.7')
    expect(clientIp(spoofed, server, 'cloudflare')).toBe('198.51.100.4')
    expect(clientIp(spoofed, server, 'none')).toBe('10.0.0.2')
    expect(clientIp(req({ 'X-Forwarded-For': 'junk, 203.0.113.7' }), server, 'forwarded')).toBe('10.0.0.2')
    expect(clientIp(req({ 'CF-Connecting-IP': '203.0.113.7, 198.51.100.4' }), server, 'cloudflare')).toBe('10.0.0.2')
    expect(clientIp(req({}), server, 'cloudflare')).toBe('10.0.0.2')
    expect(clientIp(new Request('http://x/'), undefined, 'none')).toBe('unknown')
  })

  test('addresses are bucketed: IPv4 as is, IPv6 by /64, IPv4-mapped IPv6 as IPv4', () => {
    expect(addressBucket('203.0.113.7')).toBe('203.0.113.7')
    expect(addressBucket('2001:db8:1:2:3:4:5:6')).toBe('2001:db8:1:2::/64')
    expect(addressBucket('2001:DB8:1:2::9')).toBe('2001:db8:1:2::/64')
    expect(addressBucket('2001:db8::1')).toBe('2001:db8:0:0::/64')
    expect(addressBucket('::1')).toBe('0:0:0:0::/64')
    expect(addressBucket('fe80::1%eth0')).toBe('fe80:0:0:0::/64')
    expect(addressBucket('::ffff:192.0.2.1')).toBe('192.0.2.1')
    expect(addressBucket('::ffff:c000:201')).toBe('192.0.2.1')
    expect(addressBucket('64:ff9b::192.0.2.1')).toBe('64:ff9b:0:0::/64')
  })

  test('TRUST_PROXY accepts cloudflare, 1 or nothing, and refuses anything else', () => {
    expect(parseTrustProxy(undefined)).toBe('none')
    expect(parseTrustProxy('')).toBe('none')
    expect(parseTrustProxy('0')).toBe('none')
    expect(parseTrustProxy('1')).toBe('forwarded')
    expect(parseTrustProxy('cloudflare')).toBe('cloudflare')
    for (const raw of ['true', 'yes', 'Cloudflare', 'cloudfare']) expect(() => parseTrustProxy(raw)).toThrow(/TRUST_PROXY/)
  })
})

describe('failed logins', () => {
  const ATTACKER = '203.0.113.66'
  const OWNER = '198.51.100.1'

  test('5 failures in 15 minutes from one address lock that username there, even for the right password', async () => {
    const h = setup()
    await h.register('ada')
    for (let i = 0; i < 5; i++) expectError(await h.login('ada', 'wrong password', ATTACKER), 401, 'invalid_credentials')
    const locked = await h.login('ada', PASSWORD, ATTACKER)
    expectError(locked, 429, 'rate_limited')
    expect(Number(locked.headers.get('Retry-After'))).toBeGreaterThan(14 * 60)
    // Case does not dodge the lock; other accounts are unaffected.
    expectError(await h.login('ADA', PASSWORD, ATTACKER), 429, 'rate_limited')
    await h.register('bob')
    expect((await h.login('bob', PASSWORD, ATTACKER)).status).toBe(200)
    h.advance(15 * MINUTE)
    expect((await h.login('ada', PASSWORD, ATTACKER)).status).toBe(200)
  })

  test("an outsider's failures do not lock the owner out of signing in from their own address", async () => {
    const h = setup()
    await h.register('ada')
    for (let i = 0; i < 6; i++) await h.login('ada', 'wrong password', ATTACKER)
    expectError(await h.login('ada', PASSWORD, ATTACKER), 429, 'rate_limited')
    expect((await h.login('ada', PASSWORD, OWNER)).status).toBe(200)
  })

  test('at most 50 attempts per username per hour, from all addresses together', async () => {
    const h = setup()
    await h.register('ada')
    const statuses: number[] = []
    for (let i = 0; i < 60; i++) statuses.push((await h.login('ada', 'wrong password')).status)
    expect(statuses.filter((status) => status === 401)).toHaveLength(50)
    expect(statuses.filter((status) => status === 429)).toHaveLength(10)
    const capped = await h.login('ada', PASSWORD)
    expectError(capped, 429, 'rate_limited')
    expect(Number(capped.headers.get('Retry-After'))).toBeGreaterThan(59 * 60)
    h.advance(60 * MINUTE)
    expect((await h.login('ada')).status).toBe(200)
  })

  test('parallel wrong logins cannot outrun the lockout', async () => {
    const h = setup()
    await h.register('ada')
    const replies = await Promise.all(Array.from({ length: 10 }, () => h.login('ada', 'wrong password', '198.51.100.7')))
    const statuses = replies.map((reply) => reply.status)
    expect(statuses.filter((status) => status === 401).length).toBeLessThanOrEqual(5)
    expect(statuses.filter((status) => status === 429).length).toBeGreaterThanOrEqual(5)
  })

  test('parallel wrong current passwords cannot outrun the lockout', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const replies = await Promise.all(
      Array.from({ length: 10 }, () =>
        h.call('POST', '/v1/auth/password', { token, body: { currentPassword: 'not the password', newPassword: 'whatever works' } }),
      ),
    )
    const statuses = replies.map((reply) => reply.status)
    expect(statuses.filter((status) => status === 401).length).toBeLessThanOrEqual(5)
    expect(statuses.filter((status) => status === 429).length).toBeGreaterThanOrEqual(5)
  })

  test('a successful login clears earlier failures', async () => {
    const h = setup()
    await h.register('ada')
    for (let i = 0; i < 4; i++) await h.login('ada', 'wrong password', OWNER)
    expect((await h.login('ada', PASSWORD, OWNER)).status).toBe(200)
    for (let i = 0; i < 4; i++) await h.login('ada', 'wrong password', OWNER)
    expect((await h.login('ada', PASSWORD, OWNER)).status).toBe(200)
  })

  test('wrong current passwords lock password checks for that session only', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const other = (await h.login('ada')).body.token
    const change = (session: string, currentPassword: string) =>
      h.call('POST', '/v1/auth/password', { token: session, body: { currentPassword, newPassword: 'whatever works' }, ip: h.freshIp() })
    for (let i = 0; i < 5; i++) expectError(await change(token, 'not the password'), 401, 'invalid_credentials')
    expectError(await change(token, PASSWORD), 429, 'rate_limited')
    expectError(await h.call('DELETE', '/v1/me', { token, body: { password: PASSWORD } }), 429, 'rate_limited')
    // Another signed-in device, and signing in, are unaffected.
    expect((await h.login('ada')).status).toBe(200)
    expect((await change(other, PASSWORD)).status).toBe(204)
  })

  test("an outsider can never stop the owner changing the password or deleting the account", async () => {
    const h = setup()
    const { token } = await h.register('ada')
    for (let i = 0; i < 60; i++) await h.login('ada', 'wrong password')
    expectError(await h.login('ada'), 429, 'rate_limited')
    const changed = await h.call('POST', '/v1/auth/password', {
      token,
      body: { currentPassword: PASSWORD, newPassword: 'a brand new secret' },
    })
    expect(changed.status).toBe(204)
    expect((await h.call('DELETE', '/v1/me', { token, body: { password: 'a brand new secret' } })).status).toBe(204)
  })
})

describe('writes per user', () => {
  test('60 writes per minute per user', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const other = await h.register('bob')
    for (let i = 0; i < 60; i++) {
      const reply = await h.call('PATCH', '/v1/me/profile', { token, body: { tint: 'ocean' } })
      expect(reply.status).toBe(200)
    }
    const limited = await h.call('PATCH', '/v1/me/profile', { token, body: { tint: 'ocean' } })
    expectError(limited, 429, 'rate_limited')
    expect(limited.headers.get('Retry-After')).toBeTruthy()
    // Reads are not writes, and other users have their own budget.
    expect((await h.call('GET', '/v1/me', { token })).status).toBe(200)
    expect((await h.call('PATCH', '/v1/me/profile', { token: other.token, body: { tint: 'iris' } })).status).toBe(200)
    h.advance(MINUTE)
    expect((await h.call('PATCH', '/v1/me/profile', { token, body: { tint: 'ocean' } })).status).toBe(200)
  })
})

test('limits are per app instance', async () => {
  const make = () =>
    createApp({ db: openDatabase(':memory:'), log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })
  const first = make()
  const body = JSON.stringify({ username: 'ada', password: PASSWORD })
  for (let i = 0; i < 10; i++) await first(new Request('http://x/v1/auth/login', { method: 'POST', body }))
  expect((await first(new Request('http://x/v1/auth/login', { method: 'POST', body }))).status).toBe(429)
  expect((await make()(new Request('http://x/v1/auth/login', { method: 'POST', body }))).status).toBe(401)
})
