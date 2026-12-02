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

const LEET: Record<string, string> = { '0': 'o', '1': 'i', '3': 'e', '4': 'a', '5': 's', '7': 't', '8': 'b' }

function isOffensive(name: string): boolean {
  const squashed = name.replace(/[._]/g, '')
  const unleeted = squashed.replace(/[0134578]/g, (digit) => LEET[digit] ?? digit)
  return OFFENSIVE.some((word) => name.includes(word) || squashed.includes(word) || unleeted.includes(word))
}

/** The stored (lowercased) form of a valid username, or null when the input breaks a rule. */
export function canonicalUsername(input: unknown): string | null {
  if (typeof input !== 'string' || !USERNAME_INPUT.test(input)) return null
  const name = input.toLowerCase()
  if (name.startsWith('.') || name.endsWith('.')) return null
  if (RESERVED.has(name) || isOffensive(name)) return null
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

function parseBio(input: unknown): string | null | undefined {
  if (input === null) return null
  if (typeof input !== 'string') return undefined
  const clean = input.replace(/[\r\n\t]+/g, ' ').trim()
  if ([...clean].length > 80) return undefined
  if (clean.length > 0 && isOffensive(clean.toLowerCase())) return undefined
  return clean.length === 0 ? null : clean
}

/** Detect a valid JPEG, PNG or WebP image by its magic bytes, never trusting Content-Type alone. */
export function detectImageType(bytes: Uint8Array): 'image/jpeg' | 'image/png' | 'image/webp' | null {
  if (bytes.byteLength < 12) return null
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return 'image/jpeg'
  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a
  ) {
    return 'image/png'
  }
  // WebP: RIFF....WEBP
  if (
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    return 'image/webp'
  }
  return null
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
    if (value === null) continue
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

export function isReportReason(input: unknown): input is string {
  if (typeof input !== 'string' || input.trim().length === 0) return false
  return [...input].length <= 500
}
