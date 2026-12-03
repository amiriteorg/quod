/** Input rules from docs/API.md "Conventions". Pure functions: callers decide which error to raise. */

import type { Difficulty } from './engine/grader.ts'

const USERNAME_INPUT = /^[A-Za-z0-9_.]{3,20}$/
const RESERVED = new Set([
  'admin',
  'root',
  'quod',
  'support',
  'moderator',
  'system',
  'api',
  'null',
  'undefined',
])

/**
 * Refused anywhere inside a username, after dropping separators and undoing common digit
 * substitutions. Deliberately short: a blocklist cannot be complete, reports cover the rest.
 */
const OFFENSIVE = [
  'fuck',
  'shit',
  'cunt',
  'bitch',
  'whore',
  'slut',
  'porn',
  'nigger',
  'nigga',
  'faggot',
  'retard',
  'kike',
  'nazi',
  'hitler',
]

/**
 * Refused anywhere inside a new username, the same way as OFFENSIVE, so nobody can pass as staff
 * (quod_team, quod.support, admin1, the_official). Existing accounts keep their names.
 */
const STAFF = ['quod', 'admin', 'support', 'official', 'moderator']

const LEET: Record<string, string> = { '0': 'o', '1': 'i', '3': 'e', '4': 'a', '5': 's', '7': 't', '8': 'b' }

function containsAny(name: string, words: readonly string[]): boolean {
  const squashed = name.replace(/[._]/g, '')
  const unleeted = squashed.replace(/[0134578]/g, (digit) => LEET[digit] ?? digit)
  return words.some((word) => name.includes(word) || squashed.includes(word) || unleeted.includes(word))
}

function isOffensive(name: string): boolean {
  return containsAny(name, OFFENSIVE)
}

/** The stored (lowercased) form of a valid username, or null when the input breaks a rule. */
export function canonicalUsername(input: unknown): string | null {
  if (typeof input !== 'string' || !USERNAME_INPUT.test(input)) return null
  const name = input.toLowerCase()
  if (name.startsWith('.') || name.endsWith('.')) return null
  if (RESERVED.has(name) || containsAny(name, STAFF) || isOffensive(name)) return null
  return name
}

/** Lowercased form for looking up an existing account: format only, no reserved/offensive check. */
export function lookupUsername(input: unknown): string | null {
  if (typeof input !== 'string' || !USERNAME_INPUT.test(input)) return null
  return input.toLowerCase()
}

export function isValidPassword(input: unknown): input is string {
  if (typeof input !== 'string') return false
  const length = [...input].length
  return length >= 8 && length <= 128
}

const COSMETIC_ID = /^[a-z0-9-]{1,32}$/

export function isCosmeticId(input: unknown): input is string {
  return typeof input === 'string' && COSMETIC_ID.test(input)
}

export const DIFFICULTIES: readonly Difficulty[] = ['easy', 'medium', 'hard']

export function isDifficulty(input: unknown): input is Difficulty {
  return typeof input === 'string' && (DIFFICULTIES as readonly string[]).includes(input)
}

export function isIntegerIn(input: unknown, min: number, max: number): input is number {
  return typeof input === 'number' && Number.isInteger(input) && input >= min && input <= max
}

export function isPlainObject(input: unknown): input is Record<string, unknown> {
  return typeof input === 'object' && input !== null && !Array.isArray(input)
}

export type Avatar = {
  sticker: string
  color: string
  frame?: string
  imageVersion?: string | null
}

export type ProfilePatch = {
  avatar?: { sticker: string; color: string; frame?: string }
  title?: string | null
  showcase?: string[]
  tint?: string
  banner?: string
  bio?: string | null
}

function parseAvatar(input: unknown): { sticker: string; color: string; frame?: string } | null {
  if (!isPlainObject(input)) return null
  const { sticker, color, frame } = input
  if (!isCosmeticId(sticker) || !isCosmeticId(color)) return null
  if (frame !== undefined && !isCosmeticId(frame)) return null
  return frame === undefined ? { sticker, color } : { sticker, color, frame }
}

function parseShowcase(input: unknown): string[] | null {
  if (!Array.isArray(input) || input.length > 3) return null
  if (!input.every(isCosmeticId)) return null
  if (new Set(input).size !== input.length) return null
  return input.slice()
}

/** Control (Cc) and format (Cf) characters, such as ESC, bidi overrides and zero-width spaces. */
const INVISIBLE = /[\p{Cc}\p{Cf}]/gu
const ZERO_WIDTH_JOINER = '\u200d'

/**
 * Free text as other players and the operator will see it: line breaks and tabs become one
 * space; other control and format characters are removed (they can flip text direction in the
 * app or inject terminal escapes when reports are read), except the zero-width joiner that emoji
 * sequences need; the result is NFC and trimmed.
 */
export function cleanText(input: string): string {
  return input
    .replace(/[\r\n\t]+/g, ' ')
    .replace(INVISIBLE, (char) => (char === ZERO_WIDTH_JOINER ? char : ''))
    .normalize('NFC')
    .trim()
}

function parseBio(input: unknown): string | null | undefined {
  if (input === null) return null
  if (typeof input !== 'string') return undefined
  const clean = cleanText(input)
  if ([...clean].length > 80) return undefined
  if (clean.length > 0 && isOffensive(clean.toLowerCase())) return undefined
  return clean.length === 0 ? null : clean
}

/** Validate a PATCH /me/profile body. Unknown keys are ignored; any bad known key fails the patch. */
export function parseProfilePatch(body: Record<string, unknown>): ProfilePatch | null {
  const patch: ProfilePatch = {}
  if ('avatar' in body) {
    const avatar = parseAvatar(body.avatar)
    if (!avatar) return null
    patch.avatar = avatar
  }
  if ('title' in body) {
    if (body.title !== null && !isCosmeticId(body.title)) return null
    patch.title = body.title
  }
  if ('showcase' in body) {
    const showcase = parseShowcase(body.showcase)
    if (!showcase) return null
    patch.showcase = showcase
  }
  if ('tint' in body) {
    if (!isCosmeticId(body.tint)) return null
    patch.tint = body.tint
  }
  if ('banner' in body) {
    if (!isCosmeticId(body.banner)) return null
    patch.banner = body.banner
  }
  if ('bio' in body) {
    const bio = parseBio(body.bio)
    if (bio === undefined) return null
    patch.bio = bio
  }
  return patch
}

export type Stats = {
  solved: number
  streak: number
  longestStreak: number
  best: Record<Difficulty, number | null>
  trophies: number
  stickers: number
}

export const EMPTY_STATS: Stats = {
  solved: 0,
  streak: 0,
  longestStreak: 0,
  best: { easy: null, medium: null, hard: null },
  trophies: 0,
  stickers: 0,
}

const MAX_COUNT = 10_000_000
const COUNTERS = ['solved', 'streak', 'longestStreak', 'trophies', 'stickers'] as const

function parseBest(input: unknown): Stats['best'] | null {
  if (!isPlainObject(input)) return null
  const best: Stats['best'] = { easy: null, medium: null, hard: null }
  for (const difficulty of DIFFICULTIES) {
    const value = input[difficulty]
    // The app's JSONEncoder leaves a nil best out rather than writing null.
    if (value === null || value === undefined) continue
    if (!isIntegerIn(value, 0, MAX_COUNT)) return null
    best[difficulty] = value
  }
  return best
}

/** Validate a PUT /me/stats body. Keeps only the known fields. */
export function parseStats(body: Record<string, unknown>): Stats | null {
  const best = parseBest(body.best)
  if (!best) return null
  const stats: Stats = { ...EMPTY_STATS, best }
  for (const key of COUNTERS) {
    const value = body[key]
    if (!isIntegerIn(value, 0, MAX_COUNT)) return null
    stats[key] = value
  }
  return stats
}

/** A report reason, cleaned (see cleanText): 1 to 500 characters, or null. */
export function parseReportReason(input: unknown): string | null {
  if (typeof input !== 'string') return null
  const clean = cleanText(input)
  return clean.length > 0 && [...clean].length <= 500 ? clean : null
}
