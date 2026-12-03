import { Database } from 'bun:sqlite'
import { afterEach, describe, expect, test } from 'bun:test'
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { createApp } from '../src/app.ts'
import { migrate, openDatabase, SCHEMA_VERSION } from '../src/db.ts'
import { escapeText, runAdmin } from '../src/tools/admin.ts'
import { expectError, MINUTE, PASSWORD, score, setup, type Harness } from './helpers.ts'
import { jpegWithComment, REAL_JPEG } from './images.ts'

const TODAY = '2026-12-02'
const PUBLIC_BOARD = `/v1/public/leaderboards/${TODAY}/medium`

type Run = { status: number; out: string; err: string }

function admin(h: Harness, ...args: string[]): Run {
  const out: string[] = []
  const err: string[] = []
  const status = runAdmin(h.db, args, h.now(), { out: (line) => out.push(line), err: (line) => err.push(line) })
  return { status, out: out.join('\n'), err: err.join('\n') }
}

async function submit(h: Harness, token: string, date: string, overrides: Record<string, unknown> = {}): Promise<void> {
  const reply = await h.call('POST', '/v1/scores', { token, body: score(date, overrides) })
  if (reply.status !== 201) throw new Error(reply.text)
  h.advance(MINUTE)
}

async function report(h: Harness, token: string, username: string, reason: string): Promise<void> {
  expect((await h.call('POST', '/v1/reports', { token, body: { username, reason } })).status).toBe(202)
}

/** Matches a string that starts with `prefix` (Bun's expect has no stringStartingWith). */
const startingWith = (prefix: string) => expect.stringMatching(new RegExp(`^${prefix.replace(/[.*+?^${}()|[\]\\/]/g, '\\$&')}`))
const count = (h: Harness, sql: string) => h.db.query<{ n: number }, []>(`SELECT COUNT(*) AS n FROM ${sql}`).get()?.n
const boardNames = async (h: Harness) =>
  ((await h.call('GET', PUBLIC_BOARD)).body.entries as { username: string }[]).map((entry) => entry.username)

describe('admin reports and resolve', () => {
  test('reports lists open reports oldest first, escaping control characters; --all adds resolved ones', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    await report(h, ada.token, 'bob', 'rude bio')
    // A reason stored before the server cleaned free text.
    h.db.run(
      `INSERT INTO reports (reporter_id, reported_id, reported_username, reason, created_at)
       VALUES (1, 2, 'bob', 'evil \u001b[2J‮name\\x' || char(10) || 'two', ${h.now() + MINUTE})`,
    )
    let run = admin(h, 'reports')
    expect(run.status).toBe(0)
    expect(run.out).toBe(
      [
        '#1  2026-12-02 12:00Z  by ada about bob: "rude bio"',
        '#2  2026-12-02 12:01Z  by ada about bob: "evil \\u{1b}[2J\\u{202e}name\\\\x\\u{a}two"',
        '2 open reports.',
      ].join('\n'),
    )
    expect(admin(h, 'resolve', '1', 'cleared the bio').status).toBe(0)
    expect(admin(h, 'reports').out).toBe(run.out.split('\n')[1] + '\n1 open report.')
    run = admin(h, 'reports', '--all')
    expect(run.out.split('\n')).toEqual([
      '#1  2026-12-02 12:00Z  by ada about bob: "rude bio"  [resolved 2026-12-02 12:00Z: "cleared the bio"]',
      expect.stringContaining('#2  '),
      '2 reports, 1 open.',
    ])
  })

  test('reports marks a reported player who was suspended or deleted', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    await h.register('cyd')
    await report(h, ada.token, 'bob', 'spam')
    await report(h, ada.token, 'cyd', 'spam')
    admin(h, 'suspend', 'bob', 'spam', '--yes')
    admin(h, 'delete-account', 'cyd', '--yes')
    expect(admin(h, 'reports').out.split('\n').slice(0, 2)).toEqual([
      '#1  2026-12-02 12:00Z  by ada about bob (suspended): "spam"',
      '#2  2026-12-02 12:00Z  by ada about cyd (account deleted): "spam"',
    ])
  })

  test('resolve stores a note, and a second resolve corrects it without moving the time', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await h.register('bob')
    await report(h, ada.token, 'bob', 'spam')
    let run = admin(h, 'resolve', '1', 'warned', 'by', 'email')
    expect(run).toEqual({ status: 0, out: 'Resolved report #1 (by ada about bob): "warned by email".', err: '' })
    const resolvedAt = h.now()
    h.advance(MINUTE)
    run = admin(h, 'resolve', '1', 'suspended instead')
    expect(run.out).toBe(
      'Changed the note on report #1 (by ada about bob), resolved 2026-12-02 12:00Z, from "warned by email" to "suspended instead".',
    )
    expect(h.db.query('SELECT resolved_at, resolution FROM reports').get()).toEqual({ resolved_at: resolvedAt, resolution: 'suspended instead' })

    expect(admin(h, 'resolve', '9', 'x')).toMatchObject({ status: 1, err: 'No report #9.' })
    expect(admin(h, 'resolve', 'one', 'x').status).toBe(2)
    expect(admin(h, 'resolve', '1').status).toBe(2)
    expect(admin(h, 'resolve', '1', '​\u0007').status).toBe(2)
    expect(h.db.query('SELECT resolution FROM reports').get()).toEqual({ resolution: 'suspended instead' })
  })
})

describe('admin user', () => {
  test('shows the profile, bio, avatar, stats, recent scores with ids and open reports, and no secrets', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('PATCH', '/v1/me/profile', { token: bob.token, body: { bio: 'hi there' } })
    const avatar = await h.call('PUT', '/v1/me/avatar', { token: bob.token, rawBody: REAL_JPEG })
    await submit(h, bob.token, TODAY, { seconds: 300 })
    await submit(h, bob.token, TODAY, { difficulty: 'easy', seconds: 200, hints: 1 })
    await report(h, ada.token, 'bob', 'rude bio')

    const run = admin(h, 'user', 'BOB')
    expect(run.status).toBe(0)
    const lines = run.out.split('\n')
    expect(lines.slice(0, 3)).toEqual(['bob (id 2)', '  status    active', '  joined    2026-12-02 (2026-12-02 12:00Z)'])
    expect(lines).toContain(`  avatar    image image/jpeg, ${REAL_JPEG.byteLength} bytes, version ${avatar.body.profile.avatar.imageVersion}; sticker pencil, color tangerine, frame none`)
    expect(lines).toContain('  bio       "hi there"')
    expect(lines).toContain('  verified  solved 2, streak 1, longest 1, best easy -, medium 300 s, hard - (public views)')
    expect(lines).toContain('  sessions  1 signed in')
    expect(lines).toContain('  reports   0 filed by them, 1 about them (1 open)')
    expect(lines.slice(-5)).toEqual([
      'Recent scores, newest first (2 of 2; 0 hidden):',
      '  bob/2026-12-02/easy/unranked  200 s, 0 mistakes, 1 hint, solved on 2026-12-02, sent 2026-12-02 12:01Z',
      '  bob/2026-12-02/medium/ranked  300 s, 0 mistakes, 0 hints, solved on 2026-12-02, sent 2026-12-02 12:00Z',
      'Open reports about bob:',
      '  #1  2026-12-02 12:02Z  by ada: "rude bio"',
    ])

    const hash = h.db.query<{ password_hash: string }, []>("SELECT password_hash FROM users WHERE username = 'bob'").get()?.password_hash ?? ''
    const tokenHash = h.db.query<{ token_hash: string }, []>('SELECT token_hash FROM sessions WHERE user_id = 2').get()?.token_hash ?? ''
    for (const secret of [hash, tokenHash, bob.token, '$argon2']) expect(run.out).not.toContain(secret)
  })

  test('an unknown player is not found', () => {
    const h = setup()
    expect(admin(h, 'user', 'nobody')).toEqual({ status: 1, out: '', err: 'No player named "nobody".' })
    expect(admin(h, 'user', '../etc').status).toBe(1)
  })
})

describe('admin hide-score, unhide-score and hide-scores', () => {
  test('hide-score takes one score off the boards and out of verified stats; unhide-score puts it back', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await submit(h, ada.token, TODAY, { seconds: 300 })
    await submit(h, bob.token, TODAY, { seconds: 402 })
    const players = async () => (await h.call('GET', '/v1/public/players')).body.players[0]

    const run = admin(h, 'hide-score', 'ada/2026-12-02/medium/ranked')
    expect(run.status).toBe(0)
    expect(run.out).toBe(
      [
        'Hid ada/2026-12-02/medium/ranked  300 s, 0 mistakes, 0 hints, solved on 2026-12-02, sent 2026-12-02 12:00Z.',
        'Verified stats were solved 1, streak 1, longest 1, best easy -, medium 300 s, hard -;',
        '  now solved 0, streak 0, longest 0, best easy -, medium -, hard -.',
      ].join('\n'),
    )
    expect(await boardNames(h)).toEqual(['bob'])
    expect((await players()).username).toBe('bob')
    expect(admin(h, 'hide-score', 'ada/2026-12-02/medium/ranked').out).toBe('ada/2026-12-02/medium/ranked is already hidden; nothing changed.')

    expect(admin(h, 'unhide-score', 'ada/2026-12-02/medium/ranked').out).toStartWith('Unhid ada/2026-12-02/medium/ranked  300 s')
    expect(await boardNames(h)).toEqual(['ada', 'bob'])
    expect(await players()).toMatchObject({ username: 'ada', stats: { solved: 1, best: { medium: 300 } } })
    expect(admin(h, 'unhide-score', 'ada/2026-12-02/medium/ranked').out).toBe('ada/2026-12-02/medium/ranked is already shown; nothing changed.')
  })

  test('a score id must name an existing score', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await submit(h, ada.token, TODAY)
    expect(admin(h, 'hide-score', 'ada/2026-12-02/medium/unranked')).toMatchObject({ status: 1, err: 'No score ada/2026-12-02/medium/unranked.' })
    expect(admin(h, 'hide-score', 'zed/2026-12-02/medium/ranked')).toMatchObject({ status: 1, err: 'No player named "zed".' })
    for (const bad of ['ada', 'ada/2026-12-02/medium', 'ada/2026-12-02/extreme/ranked', 'ada/12-02/medium/ranked', 'ada/2026-12-02/medium/ranked/x']) {
      expect(admin(h, 'hide-score', bad).status).toBe(2)
    }
    expect(count(h, 'scores WHERE hidden_at IS NOT NULL')).toBe(0)
  })

  test('hide-scores lists what it would hide without --yes, then hides all shown scores or those of one date', async () => {
    const h = setup()
    const ada = await h.register('ada')
    await submit(h, ada.token, TODAY, { seconds: 300 })
    await submit(h, ada.token, TODAY, { difficulty: 'easy', seconds: 200 })
    h.advance(24 * 60 * MINUTE)
    await submit(h, ada.token, '2026-12-03', { seconds: 310 })

    let run = admin(h, 'hide-scores', 'ada')
    expect(run.status).toBe(1)
    expect(run.out.split('\n')).toEqual([
      'Would hide 3 scores of ada:',
      startingWith('  ada/2026-12-02/easy/ranked  200 s'),
      startingWith('  ada/2026-12-02/medium/ranked  300 s'),
      startingWith('  ada/2026-12-03/medium/ranked  310 s'),
      'Nothing changed. Run again with --yes to hide them.',
    ])
    expect(count(h, 'scores WHERE hidden_at IS NOT NULL')).toBe(0)

    run = admin(h, 'hide-scores', 'ada', '--date', TODAY, '--yes')
    expect(run.status).toBe(0)
    expect(run.out.split('\n').slice(0, 3)).toEqual([
      'Hid 2 scores of ada on 2026-12-02:',
      startingWith('  ada/2026-12-02/easy/ranked'),
      startingWith('  ada/2026-12-02/medium/ranked'),
    ])
    expect(run.out).toContain('now solved 1, streak 1, longest 1, best easy -, medium 310 s, hard -.')
    expect(count(h, "scores WHERE hidden_at IS NOT NULL AND date = '2026-12-02'")).toBe(2)
    expect(count(h, "scores WHERE hidden_at IS NULL AND date = '2026-12-03'")).toBe(1)

    expect(admin(h, 'hide-scores', 'ada', `--date=${TODAY}`, '--yes').out).toBe('ada has no shown scores on 2026-12-02; nothing changed.')
    expect(admin(h, 'hide-scores', 'ada', '--yes').out).toStartWith('Hid 1 score of ada:')
    expect(count(h, 'scores WHERE hidden_at IS NULL')).toBe(0)
  })
})

describe('admin clear-bio and clear-avatar', () => {
  test('clear-bio removes the bio', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.call('PATCH', '/v1/me/profile', { token: bob.token, body: { bio: 'buy cheap coins' } })
    expect(admin(h, 'clear-bio', 'bob')).toEqual({ status: 0, out: 'Cleared bob\'s bio, which was "buy cheap coins".', err: '' })
    expect((await h.call('GET', '/v1/users/bob', { token: ada.token })).body.profile.bio).toBeNull()
    expect(admin(h, 'clear-bio', 'bob').out).toBe('bob has no bio; nothing changed.')
  })

  test('clear-avatar removes the image and retires its version, so profiles show the sticker', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    const version = (await h.call('PUT', '/v1/me/avatar', { token: bob.token, rawBody: REAL_JPEG })).body.profile.avatar.imageVersion
    const run = admin(h, 'clear-avatar', 'bob')
    expect(run.status).toBe(0)
    expect(run.out.split('\n')).toEqual([
      `Removed bob's avatar image (image/jpeg, ${REAL_JPEG.byteLength} bytes) and retired version ${version}; profiles show the sticker.`,
      `Cloudflare may still serve a cached copy of the image; purge https://api.quod.app/v1/users/bob/avatar?v=${version}`,
    ])
    expect((await h.call('GET', '/v1/users/bob', { token: ada.token })).body.profile.avatar).toEqual({
      sticker: 'pencil',
      color: 'tangerine',
      frame: 'none',
      imageVersion: null,
    })
    expect((await h.app(new Request(`http://quod.test/v1/users/bob/avatar?v=${version}`))).status).toBe(404)
    expect(count(h, 'avatars')).toBe(0)
    // A restored backup will not bring the image back (src/erasures.ts).
    expect(h.db.query('SELECT kind, detail FROM erasures').all()).toEqual([{ kind: 'avatar', detail: version }])
    expect(admin(h, 'clear-avatar', 'bob').out).toBe('bob has no avatar image; nothing changed.')
  })
})

describe('admin suspend and unsuspend', () => {
  test('suspend needs --yes, then signs the player out and hides them; unsuspend brings them back', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')

    let run = admin(h, 'suspend', 'bob', 'slurs', 'in', 'bio')
    expect(run).toEqual({
      status: 1,
      out: 'Would suspend bob ("slurs in bio") and delete 1 session.\nNothing changed. Run again with --yes to suspend.',
      err: '',
    })
    expect((await h.call('GET', '/v1/me', { token: bob.token })).status).toBe(200)

    run = admin(h, 'suspend', 'bob', 'slurs in bio', '--yes')
    expect(run.status).toBe(0)
    expect(run.out).toStartWith('Suspended bob: "slurs in bio". Deleted 1 session.')
    expect(h.db.query("SELECT suspended_at, suspension_note FROM users WHERE username = 'bob'").get()).toEqual({
      suspended_at: h.now(),
      suspension_note: 'slurs in bio',
    })
    expect(count(h, 'sessions WHERE user_id = 2')).toBe(0)
    expectError(await h.call('GET', '/v1/me', { token: bob.token }), 401, 'unauthorized')
    expectError(await h.login('bob'), 403, 'suspended')
    expectError(await h.call('GET', '/v1/users/bob', { token: ada.token }), 404, 'not_found')
    expect(admin(h, 'suspend', 'bob', 'again', '--yes').out).toBe(
      'bob is already suspended, since 2026-12-02 12:00Z: "slurs in bio"; nothing changed.',
    )

    run = admin(h, 'unsuspend', 'bob')
    expect(run.out).toBe('Unsuspended bob, suspended since 2026-12-02 12:00Z: "slurs in bio". They can sign in again and are shown as before.')
    expect((await h.login('bob')).status).toBe(200)
    expect((await h.call('GET', '/v1/users/bob', { token: ada.token })).status).toBe(200)
    expect(admin(h, 'unsuspend', 'bob').out).toBe('bob is not suspended; nothing changed.')
  })

  test('suspend needs a note', async () => {
    const h = setup()
    await h.register('bob')
    expect(admin(h, 'suspend', 'bob', '--yes').status).toBe(2)
    expect(admin(h, 'suspend', 'bob', ' ', '--yes')).toMatchObject({ status: 2, err: 'A note is 1 to 500 characters.' })
    expect(count(h, 'users WHERE suspended_at IS NOT NULL')).toBe(0)
  })
})

describe('admin delete-account', () => {
  test('needs --yes, then deletes the account as DELETE /me does and frees the name', async () => {
    const h = setup()
    const ada = await h.register('ada')
    const bob = await h.register('bob')
    await h.register('cyd')
    await h.call('PUT', '/v1/me/avatar', { token: bob.token, rawBody: REAL_JPEG })
    await submit(h, bob.token, TODAY)
    await h.call('POST', '/v1/friends/bob', { token: ada.token })
    await h.call('POST', '/v1/friends/ada', { token: bob.token })
    await h.call('POST', '/v1/friends/cyd', { token: bob.token })
    await h.call('POST', '/v1/blocks/cyd', { token: bob.token })
    await report(h, bob.token, 'ada', 'spam')
    await report(h, ada.token, 'bob', 'cheating')
    const owned = [
      'sessions WHERE user_id = 2',
      'scores WHERE user_id = 2',
      'friendships WHERE user_id = 2 OR friend_id = 2',
      'blocks WHERE blocker_id = 2 OR blocked_id = 2',
      'reports WHERE reporter_id = 2',
      'avatars WHERE user_id = 2',
    ]

    let run = admin(h, 'delete-account', 'bob')
    expect(run.status).toBe(1)
    expect(run.out).toBe(
      'Would delete bob with 1 session, 1 score, 1 friendship, 0 friend requests, 1 block, 1 report they filed, the avatar image.\n' +
        'Nothing changed. Run again with --yes to delete the account.',
    )
    for (const table of owned) expect(count(h, table)).toBeGreaterThan(0)

    run = admin(h, 'delete-account', 'bob', '--yes')
    expect(run.status).toBe(0)
    expect(run.out.split('\n').slice(0, 2)).toEqual([
      'Deleted bob with 1 session, 1 score, 1 friendship, 0 friend requests, 1 block, 1 report they filed, the avatar image.',
      'Kept 1 report about them, without the account link. The name bob can be registered again (suspend keeps it taken).',
    ])
    for (const table of owned) expect(count(h, table)).toBe(0)
    expect(count(h, 'users')).toBe(2)
    expect(count(h, "erasures WHERE kind = 'account' AND user_id = 2")).toBe(1)
    expect(h.db.query("SELECT reported_id, reported_username, reason FROM reports").all()).toEqual([
      { reported_id: null, reported_username: 'bob', reason: 'cheating' },
    ])
    expectError(await h.call('GET', '/v1/me', { token: bob.token }), 401, 'unauthorized')
    expect((await h.call('POST', '/v1/auth/register', { body: { username: 'bob', password: PASSWORD }, ip: h.freshIp() })).status).toBe(201)
  })
})

describe('admin usage', () => {
  test('unknown commands, options and arguments are usage errors that change nothing', async () => {
    const h = setup()
    await h.register('bob')
    expect(admin(h, 'help')).toMatchObject({ status: 0, out: startingWith('usage: bun run src/tools/admin.ts <command>') })
    for (const args of [
      [],
      ['frob'],
      ['toString'],
      ['reports', '--yes'],
      ['reports', 'extra'],
      ['user'],
      ['user', 'bob', 'extra'],
      ['clear-bio', 'bob', '--yes'],
      ['hide-scores', 'bob', '--date', '2026-13-01', '--yes'],
      ['hide-scores', 'bob', '--date'],
      ['hide-scores', 'bob', '--yes=no'],
      ['delete-account', 'bob', '--force'],
    ]) {
      const run = admin(h, ...args)
      expect(run.status).toBe(2)
      expect(run.out).toBe('')
      expect(run.err).not.toBe('')
    }
    expect(count(h, 'users')).toBe(1)
  })

  test('escapeText shows control, format and separator characters and backslashes as escapes', () => {
    expect(escapeText('a\u0000b\u001bc‍d eé\\f \u{1F600}')).toBe('a\\u{0}b\\u{1b}c\\u{200d}d\\u{2028}eé\\\\f \u{1F600}')
  })
})

describe('admin command line', () => {
  const dirs: string[] = []
  afterEach(() => {
    for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
  })

  function cli(databasePath: string, ...args: string[]) {
    const result = Bun.spawnSync({
      cmd: [process.execPath, 'run', 'src/tools/admin.ts', ...args],
      cwd: join(import.meta.dir, '..'),
      env: { ...process.env, DATABASE_PATH: databasePath },
    })
    return { status: result.exitCode, out: result.stdout.toString(), err: result.stderr.toString() }
  }

  function tempPath(): string {
    const dir = mkdtempSync(join(tmpdir(), 'quod-admin-'))
    dirs.push(dir)
    return join(dir, 'quod.sqlite')
  }

  test('runs against DATABASE_PATH with foreign keys and secure_delete on, as the server does', async () => {
    const MARKER = 'ADMIN-AVATAR-RESIDUE-'
    const path = tempPath()
    const db = openDatabase(path)
    const app = createApp({ db, log: () => {}, passwordCost: { memoryCost: 1024, timeCost: 1 } })
    for (const username of ['ada', 'bob']) {
      const reply = await app(
        new Request('http://quod.test/v1/auth/register', { method: 'POST', body: JSON.stringify({ username, password: PASSWORD }) }),
      )
      expect(reply.status).toBe(201)
      const { token } = (await reply.json()) as { token: string }
      const avatar = jpegWithComment(new TextEncoder().encode(MARKER.repeat(2000)))
      const put = await app(new Request('http://quod.test/v1/me/avatar', { method: 'PUT', body: avatar, headers: { Authorization: `Bearer ${token}` } }))
      expect(put.status).toBe(200)
    }
    db.close()
    const copies = () =>
      [path, `${path}-wal`].reduce((sum, file) => sum + (existsSync(file) ? readFileSync(file).toString('latin1').split(MARKER).length - 1 : 0), 0)
    expect(copies()).toBeGreaterThan(0)

    expect(cli(path, 'clear-avatar', 'ada').status).toBe(0)
    let run = cli(path, 'delete-account', 'bob', '--yes')
    expect(run.err).toBe('')
    expect(run.status).toBe(0)
    expect(run.out).toStartWith('Deleted bob with 1 session,')

    const reopened = new Database(path, { strict: true })
    expect(reopened.query('SELECT username FROM users').all()).toEqual([{ username: 'ada' }])
    expect(reopened.query('SELECT COUNT(*) AS n FROM sessions WHERE user_id NOT IN (SELECT id FROM users)').get()).toEqual({ n: 0 })
    expect(reopened.query('SELECT COUNT(*) AS n FROM avatars').get()).toEqual({ n: 0 })
    reopened.close()
    // Neither image is left in the file's free pages.
    expect(copies()).toBe(0)
    // Both removals were noted and exported beside the database, as the server does.
    const exported = readFileSync(join(dirname(path), 'erasures.json'), 'utf8').trim().split('\n')
    expect(exported.map((line) => JSON.parse(line).kind).sort()).toEqual(['account', 'avatar'])
    run = cli(path, 'reports')
    expect(run).toMatchObject({ status: 0, out: '0 open reports.\n' })
  })

  test('never creates a database, and refuses one at another schema version', () => {
    const missing = tempPath()
    expect(cli(missing, 'reports').status).toBe(2)
    expect(existsSync(missing)).toBe(false)

    const old = tempPath()
    const db = new Database(old, { create: true, strict: true })
    migrate(db, SCHEMA_VERSION - 1)
    db.close()
    const run = cli(old, 'reports')
    expect(run.status).toBe(2)
    expect(run.err).toContain(`is at schema version ${SCHEMA_VERSION - 1}; this tool expects ${SCHEMA_VERSION}`)
  })
})
