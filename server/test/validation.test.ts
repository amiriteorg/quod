import { describe, expect, test } from 'bun:test'
import { dayNumber } from '../src/dates.ts'
import {
  canonicalUsername,
  isCosmeticId,
  cleanText,
  parseReportReason,
  isValidPassword,
  parseProfilePatch,
  parseStats,
} from '../src/validation.ts'

describe('usernames', () => {
  test('accepts the allowed alphabet and lowercases', () => {
    expect(canonicalUsername('Ada')).toBe('ada')
    expect(canonicalUsername('a_b.c9')).toBe('a_b.c9')
    expect(canonicalUsername('abc')).toBe('abc')
    expect(canonicalUsername('a'.repeat(20))).toBe('a'.repeat(20))
  })

  test('enforces length and characters', () => {
    for (const bad of ['ab', 'a'.repeat(21), 'has space', 'dash-name', 'émile', 'ada!', '', 'ab\n']) {
      expect(canonicalUsername(bad)).toBeNull()
    }
    expect(canonicalUsername(42)).toBeNull()
    expect(canonicalUsername(null)).toBeNull()
  })

  test('refuses non-ASCII letters that lowercase into ASCII', () => {
    // U+212A KELVIN SIGN lowercases to "k".
    expect(canonicalUsername('Kate')).toBeNull()
  })

  test('cannot start or end with a dot', () => {
    expect(canonicalUsername('.ada')).toBeNull()
    expect(canonicalUsername('ada.')).toBeNull()
    expect(canonicalUsername('a.da')).toBe('a.da')
  })

  test('refuses reserved names exactly', () => {
    for (const name of ['admin', 'ROOT', 'quod', 'support', 'moderator', 'system', 'api', 'null', 'undefined']) {
      expect(canonicalUsername(name)).toBeNull()
    }
    expect(canonicalUsername('admiral')).toBe('admiral')
    expect(canonicalUsername('rooty')).toBe('rooty')
  })

  test('refuses staff-sounding words anywhere, including with separators or digits', () => {
    for (const name of [
      'quod_team',
      'quod.support',
      'admin1',
      'the_official',
      'moderator2',
      'qu0d',
      '4dmin',
      'sup.port',
      'QuodHelp',
      'm0d3rat0r',
      'officialada',
    ]) {
      expect({ name, canonical: canonicalUsername(name) }).toEqual({ name, canonical: null })
    }
    expect(canonicalUsername('quadrant')).toBe('quadrant')
    expect(canonicalUsername('supper')).toBe('supper')
  })

  test('refuses offensive words anywhere, including with separators or digits', () => {
    for (const name of ['xfuckx', 'sh.it', 'b1tch', 'p0rn_star', 'n_a_z_i']) {
      expect(canonicalUsername(name)).toBeNull()
    }
    expect(canonicalUsername('grape_jam')).toBe('grape_jam')
  })
})

describe('passwords', () => {
  test('are 8 to 128 characters', () => {
    expect(isValidPassword('1234567')).toBe(false)
    expect(isValidPassword('12345678')).toBe(true)
    expect(isValidPassword('x'.repeat(128))).toBe(true)
    expect(isValidPassword('x'.repeat(129))).toBe(false)
    expect(isValidPassword(12345678)).toBe(false)
  })

  test('count characters, not UTF-16 units', () => {
    expect(isValidPassword('😀'.repeat(8))).toBe(true)
    expect(isValidPassword('😀'.repeat(129))).toBe(false)
  })
})

describe('cosmetic ids and profile patches', () => {
  test('id format', () => {
    expect(isCosmeticId('ocean')).toBe(true)
    expect(isCosmeticId('a-b-9')).toBe(true)
    expect(isCosmeticId('Ocean')).toBe(false)
    expect(isCosmeticId('a'.repeat(33))).toBe(false)
    expect(isCosmeticId('')).toBe(false)
  })

  test('patch keeps known keys and rejects bad values', () => {
    expect(parseProfilePatch({ tint: 'ocean', extra: 1 })).toEqual({ tint: 'ocean' })
    expect(parseProfilePatch({ title: null })).toEqual({ title: null })
    expect(parseProfilePatch({ showcase: ['a', 'b', 'c', 'd'] })).toBeNull()
    expect(parseProfilePatch({ showcase: ['a', 'a'] })).toBeNull()
    expect(parseProfilePatch({ avatar: { sticker: 'pencil' } })).toBeNull()
    expect(parseProfilePatch({ tint: null })).toBeNull()
  })

  test('stats need every counter and a best object', () => {
    const stats = {
      solved: 1,
      streak: 1,
      longestStreak: 2,
      best: { easy: 100, medium: null, hard: null },
      trophies: 0,
      stickers: 0,
    }
    expect(parseStats(stats)).toEqual(stats)
    expect(parseStats({ ...stats, solved: -1 })).toBeNull()
    expect(parseStats({ ...stats, streak: 1.5 })).toBeNull()
    expect(parseStats({ ...stats, best: { easy: '1' } })).toBeNull()
    const { trophies: _dropped, ...missing } = stats
    expect(parseStats(missing)).toBeNull()
  })

  test('report reasons are 1 to 500 characters', () => {
    expect(parseReportReason('spam')).toBe('spam')
    expect(parseReportReason('x'.repeat(500))).toBe('x'.repeat(500))
    expect(parseReportReason('x'.repeat(501))).toBeNull()
    expect(parseReportReason('   ')).toBeNull()
    expect(parseReportReason(42)).toBeNull()
  })

  test('free text loses control and format characters except emoji joiners, and is NFC', () => {
    expect(cleanText(' a\u0000b\u001b[1m\u007f\u0085c ')).toBe('ab[1mc')
    expect(cleanText('l\u200etr \u202ertl\u2066iso\u2069 \ufeffbom\u00adsoft')).toBe('ltr rtliso bomsoft')
    expect(cleanText('one\r\ntwo\tthree')).toBe('one two three')
    expect(cleanText('\u{1F3F3}\uFE0F\u200d\u{1F308}')).toBe('\u{1F3F3}\uFE0F\u200d\u{1F308}')
    expect(cleanText('A\u030a')).toBe('\u00c5')
  })
})

describe('dates', () => {
  test('only real calendar days parse', () => {
    expect(dayNumber('2026-12-02')).toBe(Date.UTC(2026, 11, 2) / 86_400_000)
    expect(dayNumber('2026-02-30')).toBeNull()
    expect(dayNumber('2026-12-2')).toBeNull()
    expect(dayNumber('2026-13-01')).toBeNull()
    expect(dayNumber(20261202)).toBeNull()
  })
})
