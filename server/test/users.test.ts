import { describe, expect, test } from 'bun:test'
import { expectError, setup } from './helpers.ts'

describe('GET /users/:username', () => {
  test('returns the profile and relation', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.register('cyd')
    await h.register('dee')
    await h.register('eve')

    const relation = async (name: string) => (await h.call('GET', `/v1/users/${name}`, { token: ada.token })).body.relation
    expect(await relation('ada')).toBe('self')
    expect(await relation('bob')).toBe('none')

    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    expect(await relation('bob')).toBe('outgoing')
    expect((await h.call('GET', '/v1/users/ada', { token: bob.token })).body.relation).toBe('incoming')
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    expect(await relation('bob')).toBe('friends')
    await h.call('POST', '/v1/blocks/cyd', { token: ada.token })
    expect(await relation('cyd')).toBe('blocked')

    const reply = await h.call('GET', '/v1/users/BOB', { token: ada.token })
    expect(reply.status).toBe(200)
    expect(reply.body.profile.username).toBe('bob')
    expect(Object.keys(reply.body.profile).sort()).toEqual([
      'avatar',
      'banner',
      'bio',
      'joined',
      'showcase',
      'stats',
      'tint',
      'title',
      'username',
    ])
  })

  test('404 when missing or when they blocked me', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    expectError(await h.call('GET', '/v1/users/nobody', { token: ada.token }), 404, 'not_found')
    expectError(await h.call('GET', '/v1/users/not%20valid', { token: ada.token }), 404, 'not_found')
    await h.call('POST', '/v1/blocks/ada', { token: bob.token })
    expectError(await h.call('GET', '/v1/users/bob', { token: ada.token }), 404, 'not_found')
    expect((await h.call('GET', '/v1/users/ada', { token: bob.token })).body.relation).toBe('blocked')
  })

  test('requires a token', async () => {
    const h = setup()
    await h.register('ada')
    expectError(await h.call('GET', '/v1/users/ada'), 401, 'unauthorized')
  })
})

describe('GET /users?q=', () => {
  test('prefix match, case-insensitive, sorted, at most 20', async () => {
    const h = setup()
    const viewer = await h.register('zed')
    for (let i = 0; i < 25; i++) await h.register(`ad${String(i).padStart(2, '0')}`)
    await h.register('bad')
    const reply = await h.call('GET', '/v1/users?q=AD', { token: viewer.token })
    expect(reply.status).toBe(200)
    const names = reply.body.users.map((user: { username: string }) => user.username)
    expect(names).toHaveLength(20)
    expect(names[0]).toBe('ad00')
    expect(names[19]).toBe('ad19')
    expect(names).not.toContain('bad')
  })

  test('treats _ and . literally', async () => {
    const h = setup()
    const viewer = await h.register('zed')
    await h.register('a_b')
    await h.register('axb')
    await h.register('a.b')
    const names = async (q: string) =>
      (await h.call('GET', `/v1/users?q=${encodeURIComponent(q)}`, { token: viewer.token })).body.users.map(
        (user: { username: string }) => user.username,
      )
    expect(await names('a_')).toEqual(['a_b'])
    expect(await names('a.')).toEqual(['a.b'])
  })

  test('excludes blocks in either direction', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const adam = await h.register('adam')
    await h.register('adele')
    await h.register('adrian')
    await h.call('POST', '/v1/blocks/adele', { token: ada.token })
    await h.call('POST', '/v1/blocks/ada', { token: adam.token })
    const reply = await h.call('GET', '/v1/users?q=ad', { token: ada.token })
    expect(reply.body.users.map((user: { username: string }) => user.username)).toEqual(['ada', 'adrian'])
  })

  test('unsearchable input returns nothing; missing q is a bad request', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    expect((await h.call('GET', '/v1/users?q=%25', { token })).body).toEqual({ users: [] })
    expect((await h.call('GET', '/v1/users?q=', { token })).body).toEqual({ users: [] })
    expectError(await h.call('GET', '/v1/users', { token }), 400, 'bad_request')
  })
})
