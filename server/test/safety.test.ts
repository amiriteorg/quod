import { describe, expect, test } from 'bun:test'
import { expectError, setup } from './helpers.ts'

describe('blocks', () => {
  test('blocking removes friendships and requests both ways', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const cyd = await h.register('cyd')
    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    await h.call('POST', '/v1/friends/ada', { token: cyd.token })

    expect((await h.call('POST', '/v1/blocks/bob', { token: ada.token })).status).toBe(204)
    expect((await h.call('POST', '/v1/blocks/cyd', { token: ada.token })).status).toBe(204)
    expect((await h.call('POST', '/v1/blocks/cyd', { token: ada.token })).status).toBe(204)
    expect((await h.call('GET', '/v1/friends', { token: ada.token })).body).toEqual({ friends: [], incoming: [], outgoing: [] })
    expect((await h.call('GET', '/v1/friends', { token: cyd.token })).body.outgoing).toEqual([])
    expect((await h.call('GET', '/v1/me', { token: ada.token })).body.blocked).toEqual(['bob', 'cyd'])
  })

  test('unblocking restores visibility but not friendship', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('POST', '/v1/blocks/ada', { token: bob.token })
    expectError(await h.call('GET', '/v1/users/bob', { token: ada.token }), 404, 'not_found')
    expect((await h.call('DELETE', '/v1/blocks/ada', { token: bob.token })).status).toBe(204)
    expect((await h.call('GET', '/v1/users/bob', { token: ada.token })).body.relation).toBe('none')
    expect((await h.call('DELETE', '/v1/blocks/ada', { token: bob.token })).status).toBe(204)
  })

  test('self and unknown', async () => {
    const h = setup()
    const ada = await h.register('ada')
    expectError(await h.call('POST', '/v1/blocks/ada', { token: ada.token }), 400, 'self')
    expectError(await h.call('POST', '/v1/blocks/nobody', { token: ada.token }), 404, 'not_found')
    expectError(await h.call('DELETE', '/v1/blocks/nobody', { token: ada.token }), 404, 'not_found')
  })
})

describe('reports', () => {
  test('are stored for the operator', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    const reply = await h.call('POST', '/v1/reports', { token: ada.token, body: { username: 'BOB', reason: 'x'.repeat(500) } })
    expect(reply.status).toBe(202)
    expect(reply.text).toBe('')
    const row = h.db
      .query<{ reported_username: string; reason: string; created_at: number }, []>('SELECT reported_username, reason, created_at FROM reports')
      .get()
    expect(row).toEqual({ reported_username: 'bob', reason: 'x'.repeat(500), created_at: h.now() })
  })

  test('reason is 1 to 500 characters; target must exist and not be you', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    const report = (body: unknown) => h.call('POST', '/v1/reports', { token: ada.token, body })
    expectError(await report({ username: 'bob', reason: 'x'.repeat(501) }), 400, 'bad_request')
    expectError(await report({ username: 'bob', reason: '' }), 400, 'bad_request')
    expectError(await report({ username: 'bob' }), 400, 'bad_request')
    expectError(await report({ reason: 'spam' }), 400, 'bad_request')
    expectError(await report({ username: 'nobody', reason: 'spam' }), 404, 'not_found')
    expectError(await report({ username: 'ada', reason: 'spam' }), 400, 'self')
    expect(h.db.query('SELECT COUNT(*) AS n FROM reports').get()).toEqual({ n: 0 })
  })

  test('control and format characters are stripped from the reason, and it is stored as NFC', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    const reason = 'x\u001b[31mred\u202eevil\u200b\r\nline two, cafe\u0301 \u{1F468}\u200d\u{1F469}\u200d\u{1F467}'
    expect((await h.call('POST', '/v1/reports', { token: ada.token, body: { username: 'bob', reason } })).status).toBe(202)
    expect(h.db.query('SELECT reason FROM reports').get()).toEqual({
      reason: 'x[31mredevil line two, caf\u00e9 \u{1F468}\u200d\u{1F469}\u200d\u{1F467}',
    })
    const invisible = { username: 'bob', reason: '\u202e\u200b\u0007' }
    expectError(await h.call('POST', '/v1/reports', { token: ada.token, body: invisible }), 400, 'bad_request')
  })

  test('you can report someone who blocked you', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('POST', '/v1/blocks/ada', { token: bob.token })
    expect((await h.call('POST', '/v1/reports', { token: ada.token, body: { username: 'bob', reason: 'harassment' } })).status).toBe(202)
  })
})
