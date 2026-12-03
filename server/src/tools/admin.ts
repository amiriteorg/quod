/**
 * Moderation for the operator: act on reports without hand-written SQL. In the container:
 *
 *   docker compose exec api bun run src/tools/admin.ts <command> [arguments]
 *
 * It opens the server's database (DATABASE_PATH, /data/quod.sqlite in the container) beside the
 * running server, never creates or migrates it, and writes nothing else, so it works on the
 * read-only root filesystem. It refuses a database at another schema version than its own code.
 * Output names players and scores, never password hashes or tokens; free text is escaped.
 *
 * Exit status: 0 done (also when there was nothing to change), 1 not found or not confirmed with
 * --yes (nothing changed), 2 usage or database error.
 */

import { Database } from 'bun:sqlite'
import { isDate } from '../dates.ts'
import { SCHEMA_VERSION } from '../db.ts'
import type { Difficulty } from '../engine/grader.ts'
import { PUBLIC_USER_COLUMNS, toProfile, toPublicProfile, type PublicUserRow } from '../profiles.ts'
import { eraseAccount, eraseAvatar, erasuresPathFor, exportErasures } from '../erasures.ts'
import { reconcileUserStats } from '../stats.ts'
import { cleanText, isDifficulty, lookupUsername, type Stats } from '../validation.ts'

const OK = 0
const REFUSED = 1
const USAGE = 2

/** docs/API.md's base URL, for the avatar address to purge from Cloudflare's cache. */
const API_BASE = 'https://api.quod.app/v1'
const RECENT_SCORES = 20
const MAX_NOTE = 500

export const USAGE_TEXT = `usage: bun run src/tools/admin.ts <command>

  reports [--all]                   open reports, oldest first (--all: resolved ones too)
  resolve <reportId> <note>         mark a report resolved, with a note
  user <username>                   profile, stats, recent scores with ids, open reports about them
  hide-score <scoreId>              take a score off the boards and out of verified stats
  unhide-score <scoreId>            put it back
  hide-scores <username> [--date D] --yes
                                    hide all of a player's scores, or those of one date
  clear-bio <username>              remove a bio
  clear-avatar <username>           remove an uploaded avatar image
  suspend <username> <note> --yes   sign a player out and hide them everywhere; the name stays taken
  unsuspend <username>              undo suspend
  delete-account <username> --yes   delete the account as DELETE /me does; the name becomes free

A score id is username/date/difficulty/ranked (or unranked), as \`user\` prints it.
Without --yes, suspend, hide-scores and delete-account only say what they would change.`

export type Io = { out(line: string): void; err(line: string): void }

type Flags = { all: boolean; yes: boolean; date: string | null }

type Ctx = Io & { db: Database; now: number; args: string[]; flags: Flags; saveErasures: () => void }

type Command = {
  /** Positional arguments, not counting a note. */
  args: number
  /** The rest of the arguments form a required note. */
  note?: boolean
  flags?: ReadonlyArray<'--all' | '--yes' | '--date'>
  run(ctx: Ctx): number
}

/** Free text as one safe terminal line: backslash, control, format and separator characters escaped. */
export function escapeText(text: string): string {
  return text.replace(/[\\\p{Cc}\p{Cf}\p{Zl}\p{Zp}]/gu, (char) =>
    char === '\\' ? '\\\\' : `\\u{${(char.codePointAt(0) ?? 0).toString(16)}}`,
  )
}

const quoted = (text: string) => `"${escapeText(text)}"`

function when(ms: number): string {
  return `${new Date(ms).toISOString().slice(0, 16).replace('T', ' ')}Z`
}

function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? '' : 's'}`
}

// Accounts

type Account = PublicUserRow & { created_at: number; suspended_at: number | null; suspension_note: string | null }

const ACCOUNT_COLUMNS = `${PUBLIC_USER_COLUMNS}, u.created_at, u.suspended_at, u.suspension_note`

/** Any account, suspended or not, or null after saying so. */
function findAccount(ctx: Ctx, input: string): Account | null {
  const name = lookupUsername(input)
  const row = name
    ? ctx.db.query<Account, [string]>(`SELECT ${ACCOUNT_COLUMNS} FROM users u WHERE u.username = ?`).get(name)
    : null
  if (!row) ctx.err(`No player named ${quoted(input)}.`)
  return row
}

function describeStats(stats: Stats): string {
  const best = (value: number | null) => (value === null ? '-' : `${value} s`)
  return (
    `solved ${stats.solved}, streak ${stats.streak}, longest ${stats.longestStreak}, ` +
    `best easy ${best(stats.best.easy)}, medium ${best(stats.best.medium)}, hard ${best(stats.best.hard)}`
  )
}

function verifiedStats(ctx: Ctx, userId: number): Stats {
  const row = ctx.db.query<Account, [number]>(`SELECT ${ACCOUNT_COLUMNS} FROM users u WHERE u.id = ?`).get(userId)
  if (!row) throw new Error('account vanished')
  return toPublicProfile(row, ctx.now).stats
}

/** Recompute a player's verified stats after their scores changed; returns what moved, to print. */
function restat(ctx: Ctx, userId: number): string {
  const before = describeStats(verifiedStats(ctx, userId))
  reconcileUserStats(ctx.db, userId, ctx.now)
  const after = describeStats(verifiedStats(ctx, userId))
  return before === after ? `Verified stats unchanged: ${after}.` : `Verified stats were ${before};\n  now ${after}.`
}

function avatarImage(ctx: Ctx, userId: number): { type: string; bytes: number } | null {
  return ctx.db
    .query<{ type: string; bytes: number }, [number]>('SELECT type, length(image) AS bytes FROM avatars WHERE user_id = ?')
    .get(userId)
}

/** A versioned avatar URL may sit in Cloudflare's cache for a year; only a purge removes it. */
function purgeHint(ctx: Ctx, account: Account): void {
  if (account.avatar_version === null) return
  ctx.out(`Cloudflare may still serve a cached copy of the image; purge ${API_BASE}/users/${account.username}/avatar?v=${account.avatar_version}`)
}

/** The last line of a destructive command run without --yes. */
function askForYes(ctx: Ctx, action: string): number {
  ctx.out(`Nothing changed. Run again with --yes to ${action}.`)
  return REFUSED
}

function readNote(ctx: Ctx): string | null {
  const note = cleanText(ctx.args.slice(-1)[0] ?? '')
  if (note.length > 0 && [...note].length <= MAX_NOTE) return note
  ctx.err(`A note is 1 to ${MAX_NOTE} characters.`)
  return null
}

// Scores

type ScoreKey = { userId: number; username: string; date: string; difficulty: Difficulty; ranked: 0 | 1 }

type ScoreRow = {
  date: string
  difficulty: Difficulty
  ranked: 0 | 1
  seconds: number
  mistakes: number
  hints: number
  solved_on: string
  submitted_at: number
  hidden_at: number | null
}

const SCORE_COLUMNS = 'date, difficulty, ranked, seconds, mistakes, hints, solved_on, submitted_at, hidden_at'

function scoreId(username: string, row: { date: string; difficulty: string; ranked: number }): string {
  return `${username}/${row.date}/${row.difficulty}/${row.ranked ? 'ranked' : 'unranked'}`
}

function describeScore(username: string, row: ScoreRow): string {
  const hidden = row.hidden_at === null ? '' : `  [hidden ${when(row.hidden_at)}]`
  return (
    `${scoreId(username, row)}  ${row.seconds} s, ${plural(row.mistakes, 'mistake')}, ${plural(row.hints, 'hint')}, ` +
    `solved on ${row.solved_on}, sent ${when(row.submitted_at)}${hidden}`
  )
}

/** Parse username/date/difficulty/ranked, or say why not and return the exit status. */
function parseScoreId(ctx: Ctx, input: string): ScoreKey | number {
  const [name, date, difficulty, kind, ...extra] = input.split('/')
  if (extra.length > 0 || !name || !isDate(date) || !isDifficulty(difficulty) || (kind !== 'ranked' && kind !== 'unranked')) {
    ctx.err(`${quoted(input)} is not a score id, which looks like ada/2026-12-02/medium/ranked.`)
    return USAGE
  }
  const account = findAccount(ctx, name)
  if (!account) return REFUSED
  return { userId: account.id, username: account.username, date, difficulty, ranked: kind === 'ranked' ? 1 : 0 }
}

const SCORE_KEY = 'user_id = $userId AND date = $date AND difficulty = $difficulty AND ranked = $ranked'

function setScoreHidden(ctx: Ctx, hide: boolean): number {
  const key = parseScoreId(ctx, ctx.args[0] ?? '')
  if (typeof key === 'number') return key
  const params = { userId: key.userId, date: key.date, difficulty: key.difficulty, ranked: key.ranked }
  const row = ctx.db.query<ScoreRow, typeof params>(`SELECT ${SCORE_COLUMNS} FROM scores WHERE ${SCORE_KEY}`).get(params)
  const id = scoreId(key.username, key)
  if (!row) {
    ctx.err(`No score ${id}.`)
    return REFUSED
  }
  if ((row.hidden_at !== null) === hide) {
    ctx.out(`${id} is already ${hide ? 'hidden' : 'shown'}; nothing changed.`)
    return OK
  }
  const stats = ctx.db.transaction(() => {
    ctx.db.query(`UPDATE scores SET hidden_at = $hiddenAt WHERE ${SCORE_KEY}`).run({ ...params, hiddenAt: hide ? ctx.now : null })
    return restat(ctx, key.userId)
  })()
  ctx.out(`${hide ? 'Hid' : 'Unhid'} ${describeScore(key.username, { ...row, hidden_at: null })}.`)
  ctx.out(stats)
  return OK
}

// Commands

function listReports(ctx: Ctx): number {
  type Row = {
    id: number
    created_at: number
    reporter: string
    reported_username: string
    reported_id: number | null
    reported_suspended_at: number | null
    reason: string
    resolved_at: number | null
    resolution: string | null
  }
  const rows = ctx.db
    .query<Row, { all: number }>(
      `SELECT r.id, r.created_at, p.username AS reporter, r.reported_username, r.reported_id,
              t.suspended_at AS reported_suspended_at, r.reason, r.resolved_at, r.resolution
       FROM reports r JOIN users p ON p.id = r.reporter_id LEFT JOIN users t ON t.id = r.reported_id
       WHERE $all OR r.resolved_at IS NULL
       ORDER BY r.id`,
    )
    .all({ all: ctx.flags.all ? 1 : 0 })
  for (const row of rows) {
    const state = row.reported_id === null ? ' (account deleted)' : row.reported_suspended_at !== null ? ' (suspended)' : ''
    const resolved = row.resolved_at === null ? '' : `  [resolved ${when(row.resolved_at)}: ${quoted(row.resolution ?? '')}]`
    ctx.out(`#${row.id}  ${when(row.created_at)}  by ${row.reporter} about ${row.reported_username}${state}: ${quoted(row.reason)}${resolved}`)
  }
  const open = rows.filter((row) => row.resolved_at === null).length
  ctx.out(ctx.flags.all ? `${plural(rows.length, 'report')}, ${open} open.` : `${plural(open, 'open report')}.`)
  return OK
}

function resolveReport(ctx: Ctx): number {
  const input = ctx.args[0] ?? ''
  if (!/^\d{1,15}$/.test(input)) {
    ctx.err(`${quoted(input)} is not a report id; \`reports\` lists them.`)
    return USAGE
  }
  const note = readNote(ctx)
  if (note === null) return USAGE
  const id = Number(input)
  const row = ctx.db
    .query<{ reporter: string; reported_username: string; resolved_at: number | null; resolution: string | null }, [number]>(
      `SELECT p.username AS reporter, r.reported_username, r.resolved_at, r.resolution
       FROM reports r JOIN users p ON p.id = r.reporter_id WHERE r.id = ?`,
    )
    .get(id)
  if (!row) {
    ctx.err(`No report #${id}.`)
    return REFUSED
  }
  // Re-resolving corrects the note and keeps the first resolution time.
  ctx.db.query('UPDATE reports SET resolved_at = COALESCE(resolved_at, $now), resolution = $note WHERE id = $id').run({ now: ctx.now, note, id })
  const report = `report #${id} (by ${row.reporter} about ${row.reported_username})`
  if (row.resolved_at === null) ctx.out(`Resolved ${report}: ${quoted(note)}.`)
  else ctx.out(`Changed the note on ${report}, resolved ${when(row.resolved_at)}, from ${quoted(row.resolution ?? '')} to ${quoted(note)}.`)
  return OK
}

function showUser(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  const { id } = account
  const profile = toProfile(account, ctx.now)
  const counts = ctx.db
    .query<Record<string, number>, { id: number; now: number }>(
      `SELECT
         (SELECT COUNT(*) FROM sessions WHERE user_id = $id AND expires_at > $now) AS sessions,
         (SELECT COUNT(*) FROM friendships WHERE user_id = $id) AS friends,
         (SELECT COUNT(*) FROM friend_requests WHERE to_id = $id) AS incoming,
         (SELECT COUNT(*) FROM friend_requests WHERE from_id = $id) AS outgoing,
         (SELECT COUNT(*) FROM blocks WHERE blocker_id = $id) AS blocking,
         (SELECT COUNT(*) FROM blocks WHERE blocked_id = $id) AS blockedBy,
         (SELECT COUNT(*) FROM reports WHERE reporter_id = $id) AS filed,
         (SELECT COUNT(*) FROM reports WHERE reported_id = $id) AS about,
         (SELECT COUNT(*) FROM reports WHERE reported_id = $id AND resolved_at IS NULL) AS aboutOpen,
         (SELECT COUNT(*) FROM scores WHERE user_id = $id) AS scores,
         (SELECT COUNT(*) FROM scores WHERE user_id = $id AND hidden_at IS NOT NULL) AS hidden`,
    )
    .get({ id, now: ctx.now }) ?? {}
  const count = (key: string) => counts[key] ?? 0
  const image = avatarImage(ctx, id)
  const status =
    account.suspended_at === null ? 'active' : `SUSPENDED since ${when(account.suspended_at)}: ${quoted(account.suspension_note ?? '')}`

  ctx.out(`${account.username} (id ${id})`)
  ctx.out(`  status    ${status}`)
  ctx.out(`  joined    ${account.joined} (${when(account.created_at)})`)
  ctx.out(`  avatar    ${image ? `image ${image.type}, ${image.bytes} bytes, version ${account.avatar_version}` : 'no image'}; sticker ${profile.avatar.sticker}, color ${profile.avatar.color}, frame ${profile.avatar.frame}`)
  ctx.out(`  look      title ${profile.title ?? 'none'}, tint ${profile.tint}, banner ${profile.banner}, showcase ${profile.showcase.join(' ') || 'none'}`)
  ctx.out(`  bio       ${profile.bio === null ? 'none' : quoted(profile.bio)}`)
  ctx.out(`  stats     ${describeStats(profile.stats)} (signed-in views: reported and verified merged)`)
  ctx.out(`  verified  ${describeStats(toPublicProfile(account, ctx.now).stats)} (public views)`)
  ctx.out(`  sessions  ${count('sessions')} signed in`)
  ctx.out(`  friends   ${count('friends')}; requests ${count('incoming')} in, ${count('outgoing')} out; blocking ${count('blocking')}, blocked by ${count('blockedBy')}`)
  ctx.out(`  reports   ${count('filed')} filed by them, ${count('about')} about them (${count('aboutOpen')} open)`)

  const scores = ctx.db
    .query<ScoreRow, [number]>(`SELECT ${SCORE_COLUMNS} FROM scores WHERE user_id = ? ORDER BY submitted_at DESC, date DESC LIMIT ${RECENT_SCORES}`)
    .all(id)
  ctx.out(`Recent scores, newest first (${scores.length} of ${count('scores')}; ${count('hidden')} hidden):`)
  for (const row of scores) ctx.out(`  ${describeScore(account.username, row)}`)

  const reports = ctx.db
    .query<{ id: number; created_at: number; reporter: string; reason: string }, [number]>(
      `SELECT r.id, r.created_at, p.username AS reporter, r.reason
       FROM reports r JOIN users p ON p.id = r.reporter_id
       WHERE r.reported_id = ? AND r.resolved_at IS NULL ORDER BY r.id`,
    )
    .all(id)
  ctx.out(`Open reports about ${account.username}:${reports.length === 0 ? ' none' : ''}`)
  for (const row of reports) ctx.out(`  #${row.id}  ${when(row.created_at)}  by ${row.reporter}: ${quoted(row.reason)}`)
  return OK
}

function hideScores(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  const date = ctx.flags.date
  const which = 'user_id = $id AND hidden_at IS NULL AND ($date IS NULL OR date = $date)'
  const params = { id: account.id, date }
  const rows = ctx.db.query<ScoreRow, typeof params>(`SELECT ${SCORE_COLUMNS} FROM scores WHERE ${which} ORDER BY date, difficulty, ranked DESC`).all(params)
  const on = date === null ? '' : ` on ${date}`
  if (rows.length === 0) {
    ctx.out(`${account.username} has no shown scores${on}; nothing changed.`)
    return OK
  }
  const list = () => rows.forEach((row) => ctx.out(`  ${describeScore(account.username, row)}`))
  if (!ctx.flags.yes) {
    ctx.out(`Would hide ${plural(rows.length, 'score')} of ${account.username}${on}:`)
    list()
    return askForYes(ctx, 'hide them')
  }
  const stats = ctx.db.transaction(() => {
    ctx.db.query(`UPDATE scores SET hidden_at = $now WHERE ${which}`).run({ ...params, now: ctx.now })
    return restat(ctx, account.id)
  })()
  ctx.out(`Hid ${plural(rows.length, 'score')} of ${account.username}${on}:`)
  list()
  ctx.out(stats)
  return OK
}

function clearBio(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  if (account.bio === null) {
    ctx.out(`${account.username} has no bio; nothing changed.`)
    return OK
  }
  ctx.db.query('UPDATE users SET bio = NULL WHERE id = ?').run(account.id)
  ctx.out(`Cleared ${account.username}'s bio, which was ${quoted(account.bio)}.`)
  return OK
}

function clearAvatar(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  const image = avatarImage(ctx, account.id)
  if (!image && account.avatar_version === null) {
    ctx.out(`${account.username} has no avatar image; nothing changed.`)
    return OK
  }
  // As DELETE /me/avatar: imageVersion becomes null, so the apps and quod.app stop asking for the
  // old image and show the sticker. A new non-null version would send them to a 404 instead. The
  // erasure note keeps a restored backup from bringing the image back.
  eraseAvatar(ctx.db, account.id, ctx.now)
  ctx.saveErasures()
  const what = image ? `(${image.type}, ${image.bytes} bytes)` : '(no image was stored)'
  ctx.out(`Removed ${account.username}'s avatar image ${what} and retired version ${account.avatar_version ?? 'none'}; profiles show the sticker.`)
  purgeHint(ctx, account)
  return OK
}

function suspend(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  const note = readNote(ctx)
  if (note === null) return USAGE
  if (account.suspended_at !== null) {
    ctx.out(`${account.username} is already suspended, since ${when(account.suspended_at)}: ${quoted(account.suspension_note ?? '')}; nothing changed.`)
    return OK
  }
  const sessions = ctx.db.query<{ n: number }, [number]>('SELECT COUNT(*) AS n FROM sessions WHERE user_id = ?').get(account.id)?.n ?? 0
  if (!ctx.flags.yes) {
    ctx.out(`Would suspend ${account.username} (${quoted(note)}) and delete ${plural(sessions, 'session')}.`)
    return askForYes(ctx, 'suspend')
  }
  ctx.db.transaction(() => {
    ctx.db.query('UPDATE users SET suspended_at = ?, suspension_note = ? WHERE id = ?').run(ctx.now, note, account.id)
    ctx.db.query('DELETE FROM sessions WHERE user_id = ?').run(account.id)
  })()
  ctx.out(`Suspended ${account.username}: ${quoted(note)}. Deleted ${plural(sessions, 'session')}.`)
  ctx.out('Sign-in now answers 403 suspended. Boards, players, search, profiles, friend lists and the avatar leave them out; the name stays taken.')
  purgeHint(ctx, account)
  return OK
}

function unsuspend(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  if (account.suspended_at === null) {
    ctx.out(`${account.username} is not suspended; nothing changed.`)
    return OK
  }
  ctx.db.query('UPDATE users SET suspended_at = NULL, suspension_note = NULL WHERE id = ?').run(account.id)
  ctx.out(
    `Unsuspended ${account.username}, suspended since ${when(account.suspended_at)}: ${quoted(account.suspension_note ?? '')}. ` +
      'They can sign in again and are shown as before.',
  )
  return OK
}

function removeAccount(ctx: Ctx): number {
  const account = findAccount(ctx, ctx.args[0] ?? '')
  if (!account) return REFUSED
  const foreignKeys = ctx.db.query<{ foreign_keys: number }, []>('PRAGMA foreign_keys').get()?.foreign_keys
  if (foreignKeys !== 1) {
    ctx.err('Foreign keys are off on this connection, so the delete would not cascade. Nothing changed.')
    return USAGE
  }
  const counts = ctx.db
    .query<Record<string, number>, { id: number }>(
      `SELECT
         (SELECT COUNT(*) FROM sessions WHERE user_id = $id) AS sessions,
         (SELECT COUNT(*) FROM scores WHERE user_id = $id) AS scores,
         (SELECT COUNT(*) FROM friendships WHERE user_id = $id) AS friendships,
         (SELECT COUNT(*) FROM friend_requests WHERE from_id = $id OR to_id = $id) AS requests,
         (SELECT COUNT(*) FROM blocks WHERE blocker_id = $id OR blocked_id = $id) AS blocks,
         (SELECT COUNT(*) FROM reports WHERE reporter_id = $id) AS filed,
         (SELECT COUNT(*) FROM reports WHERE reported_id = $id) AS about,
         (SELECT COUNT(*) FROM avatars WHERE user_id = $id) AS avatar`,
    )
    .get({ id: account.id }) ?? {}
  const count = (key: string) => counts[key] ?? 0
  const what =
    `${plural(count('sessions'), 'session')}, ${plural(count('scores'), 'score')}, ${plural(count('friendships'), 'friendship')}, ` +
    `${plural(count('requests'), 'friend request')}, ${plural(count('blocks'), 'block')}, ${plural(count('filed'), 'report')} they filed` +
    `${count('avatar') ? ', the avatar image' : ''}`
  if (!ctx.flags.yes) {
    ctx.out(`Would delete ${account.username} with ${what}.`)
    return askForYes(ctx, 'delete the account')
  }
  eraseAccount(ctx.db, account.id, ctx.now)
  ctx.saveErasures()
  ctx.out(`Deleted ${account.username} with ${what}.`)
  ctx.out(`Kept ${plural(count('about'), 'report')} about them, without the account link. The name ${account.username} can be registered again (suspend keeps it taken).`)
  purgeHint(ctx, account)
  return OK
}

const COMMANDS: Record<string, Command> = {
  reports: { args: 0, flags: ['--all'], run: listReports },
  resolve: { args: 1, note: true, run: resolveReport },
  user: { args: 1, run: showUser },
  'hide-score': { args: 1, run: (ctx) => setScoreHidden(ctx, true) },
  'unhide-score': { args: 1, run: (ctx) => setScoreHidden(ctx, false) },
  'hide-scores': { args: 1, flags: ['--date', '--yes'], run: hideScores },
  'clear-bio': { args: 1, run: clearBio },
  'clear-avatar': { args: 1, run: clearAvatar },
  suspend: { args: 1, note: true, flags: ['--yes'], run: suspend },
  unsuspend: { args: 1, run: unsuspend },
  'delete-account': { args: 1, flags: ['--yes'], run: removeAccount },
}

type Parsed = { positional: string[]; flags: Flags } | { error: string }

function parseArgs(args: readonly string[], allowed: readonly string[]): Parsed {
  const positional: string[] = []
  const flags: Flags = { all: false, yes: false, date: null }
  for (let index = 0; index < args.length; index++) {
    const arg = args[index] ?? ''
    if (!arg.startsWith('--')) {
      positional.push(arg)
      continue
    }
    const [name = '', inline] = arg.split(/=(.*)/s, 2)
    if (!allowed.includes(name)) return { error: `${quoted(name)} is not an option of this command.` }
    if (name === '--date') {
      const value = inline ?? args[++index]
      if (!isDate(value)) return { error: '--date takes a date like 2026-12-02.' }
      flags.date = value
    } else if (inline !== undefined) {
      return { error: `${name} takes no value.` }
    } else {
      flags[name === '--all' ? 'all' : 'yes'] = true
    }
  }
  return { positional, flags }
}

/**
 * Run one command against an open database. Returns the exit status. Erasure notes a command writes
 * are exported to `erasuresPath` (src/erasures.ts) when given.
 */
export function runAdmin(db: Database, argv: readonly string[], now: number, io: Io, erasuresPath?: string): number {
  const [name = '', ...rest] = argv
  if (name === 'help' || name === '--help' || name === '-h') {
    io.out(USAGE_TEXT)
    return OK
  }
  const command = Object.hasOwn(COMMANDS, name) ? COMMANDS[name] : undefined
  if (!command) {
    io.err(name ? `Unknown command ${quoted(name)}.` : 'Give a command.')
    io.err(USAGE_TEXT)
    return USAGE
  }
  const parsed = parseArgs(rest, command.flags ?? [])
  if ('error' in parsed) {
    io.err(parsed.error)
    return USAGE
  }
  let args = parsed.positional
  if (command.note && args.length > command.args) {
    // An unquoted note arrives as several words.
    args = [...args.slice(0, command.args), args.slice(command.args).join(' ')]
  }
  const expected = command.args + (command.note ? 1 : 0)
  if (args.length !== expected) {
    io.err(`${name} takes ${expected === 1 ? 'one argument' : `${expected} arguments`}; see \`help\`.`)
    return USAGE
  }
  const saveErasures = () => {
    if (!erasuresPath) return
    try {
      exportErasures(db, erasuresPath)
    } catch (error) {
      io.err(`Could not export the erasure notes to ${erasuresPath} (${error instanceof Error ? error.message : String(error)}); the server exports them at its next start and the backup job every night.`)
    }
  }
  return command.run({ ...io, db, now, args, flags: parsed.flags, saveErasures })
}

/** The server's database as the server opens it, minus creating and migrating. */
export function openForAdmin(path: string): Database {
  const db = new Database(path, { readwrite: true, create: false, strict: true })
  db.run('PRAGMA busy_timeout = 5000')
  db.run('PRAGMA foreign_keys = ON')
  // As the server: freed pages are zeroed, so a cleared avatar or deleted account leaves no trace.
  db.run('PRAGMA secure_delete = ON')
  return db
}

function schemaVersion(db: Database): number {
  try {
    return db.query<{ v: number | null }, []>('SELECT MAX(version) AS v FROM schema_version').get()?.v ?? 0
  } catch {
    return 0
  }
}

if (import.meta.main) {
  const path = process.env.DATABASE_PATH ?? './data/quod.sqlite'
  const io: Io = { out: (line) => console.log(line), err: (line) => console.error(line) }
  let db: Database
  try {
    db = openForAdmin(path)
  } catch (error) {
    io.err(`Cannot open ${path}: ${error instanceof Error ? error.message : String(error)}`)
    process.exit(USAGE)
  }
  const version = schemaVersion(db)
  if (version !== SCHEMA_VERSION) {
    io.err(`${path} is at schema version ${version}; this tool expects ${SCHEMA_VERSION}. Run the tool from the server version that matches.`)
    db.close()
    process.exit(USAGE)
  }
  const status = runAdmin(db, process.argv.slice(2), Date.now(), io, erasuresPathFor(path))
  db.close()
  process.exit(status)
}
