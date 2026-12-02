import { describe, expect, test } from 'bun:test'
import { expectError, setup } from './helpers.ts'

const names = (profiles: { username: string }[]) => profiles.map((profile) => profile.username)

describe('friends', () => {
  test('request, then mutual request makes friends at once', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')

    const ask = await h.call('POST', '/v1/friends/bob', { token: ada.token })
    expect(ask.status).toBe(201)
    expect(ask.body).toEqual({ relation: 'outgoing' })
    expect((await h.call('POST', '/v1/friends/bob', { token: ada.token })).body).toEqual({ relation: 'outgoing' })

    const adaView = await h.call('GET', '/v1/friends', { token: ada.token })
    expect(names(adaView.body.outgoing)).toEqual(['bob'])
    expect(adaView.body.friends).toEqual([])
    const bobView = await h.call('GET', '/v1/friends', { token: bob.token })
    expect(names(bobView.body.incoming)).toEqual(['ada'])

    const accept = await h.call('POST', '/v1/friends/ADA', { token: bob.token })
    expect(accept.status).toBe(201)
    expect(accept.body).toEqual({ relation: 'friends' })

    for (const token of [ada.token, bob.token]) {
      const view = await h.call('GET', '/v1/friends', { token })
      expect(view.body.incoming).toEqual([])
      expect(view.body.outgoing).toEqual([])
      expect(view.body.friends).toHaveLength(1)
    }
    expect((await h.call('POST', '/v1/friends/bob', { token: ada.token })).body).toEqual({ relation: 'friends' })
  })

  test('decline, cancel and unfriend all use DELETE', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const empty = { friends: [], incoming: [], outgoing: [] }

    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    expect((await h.call('DELETE', '/v1/friends/ada', { token: bob.token })).status).toBe(204)
    expect((await h.call('GET', '/v1/friends', { token: ada.token })).body).toEqual(empty)

    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    expect((await h.call('DELETE', '/v1/friends/bob', { token: ada.token })).status).toBe(204)
    expect((await h.call('GET', '/v1/friends', { token: bob.token })).body).toEqual(empty)

    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    expect((await h.call('DELETE', '/v1/friends/bob', { token: ada.token })).status).toBe(204)
    expect((await h.call('GET', '/v1/friends', { token: bob.token })).body).toEqual(empty)
    expect((await h.call('DELETE', '/v1/friends/bob', { token: ada.token })).status).toBe(204)
  })

  test('cannot friend yourself', async () => {
    const h = setup()
    const ada = await h.register('ada')
    expectError(await h.call('POST', '/v1/friends/ada', { token: ada.token }), 400, 'self')
    expectError(await h.call('DELETE', '/v1/friends/ada', { token: ada.token }), 400, 'self')
  })

  test('unknown or blocked in either direction is 404', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.register('cyd')
    expectError(await h.call('POST', '/v1/friends/nobody', { token: ada.token }), 404, 'not_found')
    await h.call('POST', '/v1/blocks/ada', { token: bob.token })
    expectError(await h.call('POST', '/v1/friends/bob', { token: ada.token }), 404, 'not_found')
    await h.call('POST', '/v1/blocks/cyd', { token: ada.token })
    expectError(await h.call('POST', '/v1/friends/cyd', { token: ada.token }), 404, 'not_found')
    expect(h.db.query('SELECT COUNT(*) AS n FROM friend_requests').get()).toEqual({ n: 0 })
  })
})
