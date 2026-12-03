import { describe, expect, test } from 'bun:test'
import { MAX_BODY_BYTES } from '../src/http.ts'
import { expectError, PASSWORD, setup } from './helpers.ts'

describe('routing', () => {
  test('health needs no auth', async () => {
    const h = setup()
    const reply = await h.call('GET', '/v1/health')
    expect(reply.status).toBe(200)
    expect(reply.body).toEqual({ ok: true, version: 'test' })
    expect(reply.headers.get('content-type')).toContain('application/json')
  })

  test('unknown routes are 404 not_found', async () => {
    const h = setup()
    expectError(await h.call('GET', '/'), 404, 'not_found')
    expectError(await h.call('GET', '/v1/nope'), 404, 'not_found')
    expectError(await h.call('GET', '/health'), 404, 'not_found')
    expectError(await h.call('GET', '/v1/users/ada/extra'), 404, 'not_found')
    expectError(await h.call('POST', '/v2/auth/login'), 404, 'not_found')
  })

  test('a known path with the wrong method is 405 with Allow', async () => {
    const h = setup()
    const reply = await h.call('PUT', '/v1/auth/login')
    expectError(reply, 405, 'method_not_allowed')
    expect(reply.headers.get('allow')).toBe('POST, OPTIONS')
  })

  test('OPTIONS answers without failing', async () => {
    const h = setup()
    const known = await h.call('OPTIONS', '/v1/me')
    expect(known.status).toBe(204)
    expect(known.headers.get('allow')).toBe('GET, DELETE, OPTIONS')
    expectError(await h.call('OPTIONS', '/v1/nope'), 404, 'not_found')
  })

  test('malformed percent-encoding in a path is not found', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expectError(await h.call('GET', '/v1/users/%E0%A4%A', { token }), 404, 'not_found')
  })

  test('every request is logged as method, path, status and time only', async () => {
    const h = setup()
    await h.call('POST', '/v1/auth/register', { body: { username: 'ada', password: PASSWORD } })
    await h.call('GET', '/v1/users?q=secret-query')
    expect(h.lines[0]).toMatch(/^POST \/v1\/auth\/register 201 \d+\.\dms$/)
    expect(h.lines.join('\n')).not.toContain(PASSWORD)
    expect(h.lines.join('\n')).not.toContain('secret-query')
  })

  test('logs name the route pattern, never a username or other path value', async () => {
    const h = setup()
    const { token } = await h.register('grace')
    await h.call('GET', '/v1/users/grace', { token })
    await h.call('GET', '/v1/leaderboards/2026-12-02/hard', { token })
    await h.call('GET', '/v1/nowhere/grace')
    expect(h.lines).toContainEqual(expect.stringMatching(/^GET \/v1\/users\/:username 200 /))
    expect(h.lines).toContainEqual(expect.stringMatching(/^GET \(unmatched\) 404 /))
    const all = h.lines.join('\n')
    expect(all).not.toContain('grace')
    expect(all).not.toContain('2026-12-02')
  })
})

describe('bodies', () => {
  test('invalid JSON is 400 bad_request', async () => {
    const h = setup()
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: '{"username":' }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: '' }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: '[1,2]' }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: 'null' }), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/auth/register'), 400, 'bad_request')
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: new Uint8Array([0x7b, 0xff, 0x7d]) }), 400, 'bad_request')
  })

  test('bodies over 16 KB are refused, declared or streamed', async () => {
    const h = setup()
    const big = JSON.stringify({ username: 'ada', password: 'x'.repeat(MAX_BODY_BYTES) })
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: big }), 413, 'payload_too_large')
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        const chunk = new TextEncoder().encode('x'.repeat(4096))
        for (let i = 0; i < 5; i++) controller.enqueue(chunk)
        controller.close()
      },
    })
    expectError(await h.call('POST', '/v1/auth/register', { rawBody: stream, ip: h.freshIp() }), 413, 'payload_too_large')
    const { token } = await h.register('ada')
    expectError(
      await h.call('POST', '/v1/blocks/bob', { token, headers: { 'Content-Length': String(MAX_BODY_BYTES + 1) }, rawBody: 'x'.repeat(MAX_BODY_BYTES + 1) }),
      413,
      'payload_too_large',
    )
  })

  test('a body just under the cap is read', async () => {
    const h = setup()
    const padding = 'p'.repeat(MAX_BODY_BYTES - 200)
    const reply = await h.call('POST', '/v1/auth/register', { body: { username: 'ada', password: PASSWORD, padding } })
    expect(reply.status).toBe(201)
  })

  test('responses are not cacheable', async () => {
    const h = setup()
    const reply = await h.call('GET', '/v1/health')
    expect(reply.headers.get('cache-control')).toBe('no-store')
  })
})

describe('errors', () => {
  test('unexpected failures are 500 internal without details', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    h.db.run('DROP TABLE blocks')
    const reply = await h.call('GET', '/v1/me', { token })
    expectError(reply, 500, 'internal')
    expect(reply.text).not.toContain('blocks')
    expect(h.lines.some((line) => line.startsWith('error GET /v1/me'))).toBe(true)
  })

  test('the error log line names the route pattern and the error class only', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    h.db.run('DROP TABLE reports')
    const reply = await h.call('POST', '/v1/reports', { token, body: { username: 'ada', reason: 'secret-reason' } })
    expectError(reply, 400, 'self')
    await h.register('bob')
    const failed = await h.call('POST', '/v1/reports', { token, body: { username: 'bob', reason: 'secret-reason' } })
    expectError(failed, 500, 'internal')
    const errors = h.lines.filter((line) => line.startsWith('error '))
    expect(errors).toEqual(['error POST /v1/reports: SQLiteError SQLITE_ERROR'])
    expect(h.lines.join('\n')).not.toMatch(/secret-reason|bob|no such table|\n\s+at /)
  })
})
