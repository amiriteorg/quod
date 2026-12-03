import { describe, expect, test } from 'bun:test'
import { alertEmail, authorized, findProblems, type Listed, type Lister } from '../src/check.ts'

const HOUR = 60 * 60 * 1000
/** 2026-12-05T07:00:00Z, when the check runs. */
const NOW = Date.UTC(2026, 11, 5, 7, 0, 0)

function object(key: string, hoursAgo: number, size = 4096): Listed {
  return { key, uploaded: new Date(NOW - hoursAgo * HOUR), size }
}

/** A bucket listing in pages of `pageSize`, as R2 returns them. */
function bucket(objects: Listed[], pageSize = 1000): Lister & { calls: string[] } {
  const calls: string[] = []
  const list: Lister = async (prefix, cursor) => {
    calls.push(`${prefix}@${cursor ?? 0}`)
    const matching = objects.filter((o) => o.key.startsWith(prefix))
    const start = Number(cursor ?? 0)
    const end = start + pageSize
    return { objects: matching.slice(start, end), truncated: end < matching.length, cursor: end < matching.length ? String(end) : undefined }
  }
  return Object.assign(list, { calls })
}

describe('the morning check', () => {
  test('finds nothing wrong when last night’s backup and notes are there', async () => {
    const list = bucket([
      object('daily/quod-20261204T043100Z.sqlite.gz.age', 26.5),
      object('daily/quod-20261205T043100Z.sqlite.gz.age', 2.5),
      object('erasures/quod-erasures-20261205T043102Z.json.gz.age', 2.5, 200),
    ])
    expect(await findProblems(list, NOW)).toEqual([])
  })

  test('reports a missed night, with the age of the newest copy', async () => {
    const list = bucket([
      object('daily/quod-20261204T043100Z.sqlite.gz.age', 26.5),
      object('erasures/quod-erasures-20261204T043102Z.json.gz.age', 26.5, 200),
    ])
    expect(await findProblems(list, NOW)).toEqual([
      'The newest database backup, daily/quod-20261204T043100Z.sqlite.gz.age, is 26 hours old. A new one should arrive every night around 04:30 UTC.',
      'The newest erasure notes, erasures/quod-erasures-20261204T043102Z.json.gz.age, is 26 hours old. A new one should arrive every night around 04:30 UTC.',
    ])
  })

  test('reports an empty bucket and a backup too small to be real', async () => {
    expect(await findProblems(bucket([object('daily/quod-20261205T043100Z.sqlite.gz.age', 2, 90)]), NOW)).toEqual([
      'The newest database backup, daily/quod-20261205T043100Z.sqlite.gz.age, is only 90 bytes.',
      'There is no erasure notes in quod-backups at all (nothing under erasures/).',
    ])
  })

  test('reads every page of a long listing', async () => {
    const objects = Array.from({ length: 5 }, (_, i) => object(`daily/quod-2026120${i}T043100Z.sqlite.gz.age`, 30 - i * 7))
    objects.push(object('erasures/e.json.gz.age', 1))
    const list = bucket(objects, 2)
    expect(await findProblems(list, NOW)).toEqual([])
    expect(list.calls).toEqual(['daily/@0', 'daily/@2', 'daily/@4', 'erasures/@0'])
  })
})

describe('the trigger key', () => {
  const key = 'k'.repeat(64)

  test('opens only for the exact bearer key', () => {
    expect(authorized(`Bearer ${key}`, key)).toBe(true)
    expect(authorized(`Bearer ${key.slice(1)}x`, key)).toBe(false)
    expect(authorized(`Bearer ${key}x`, key)).toBe(false)
    expect(authorized(key, key)).toBe(false)
    expect(authorized(null, key)).toBe(false)
  })

  test('never opens without a configured key of real length', () => {
    expect(authorized('Bearer ', undefined)).toBe(false)
    expect(authorized('Bearer ', '')).toBe(false)
    expect(authorized('Bearer short', 'short')).toBe(false)
  })
})

describe('the alert email', () => {
  const sent = alertEmail({
    from: 'alerts@quod.app',
    to: 'owner@example.com',
    problems: ['The newest database backup is 26 hours old.'],
    test: false,
    now: new Date(NOW),
    id: 'abc',
  })

  test('is plain-text MIME with the headers Cloudflare requires, lines ending CRLF', () => {
    const blank = sent.indexOf('\r\n\r\n')
    const head = sent.slice(0, blank)
    const body = sent.slice(blank + 4)
    expect(head.split('\r\n')).toEqual([
      'From: Quod backups <alerts@quod.app>',
      'To: <owner@example.com>',
      'Subject: Quod backups need a look',
      'Date: Sat, 05 Dec 2026 07:00:00 GMT',
      'Message-ID: <abc@quod.app>',
      'MIME-Version: 1.0',
      'Content-Type: text/plain; charset=utf-8',
      'Content-Transfer-Encoding: 8bit',
    ])
    expect(body).toContain('- The newest database backup is 26 hours old.\r\n')
    expect(sent.replace(/\r\n/g, '')).not.toContain('\n')
  })

  test('says when it is a test', () => {
    const test = alertEmail({ from: 'alerts@quod.app', to: 'owner@example.com', problems: [], test: true, now: new Date(NOW), id: 'abc' })
    expect(test).toContain('Subject: Quod backups: test alert\r\n')
    expect(test).toContain('This is a test of the backup alert, sent on purpose.')
    expect(test).toContain('- Nothing: last night’s backup and erasure notes are both there.')
  })
})
