/**
 * What the morning check looks for in the quod-backups bucket, and the email it sends. No Cloudflare
 * APIs here, so it runs under `bun test` too.
 */

export type Listed = { key: string; uploaded: Date; size: number }
export type Page = { objects: Listed[]; truncated: boolean; cursor?: string }
export type Lister = (prefix: string, cursor?: string) => Promise<Page>

const HOUR = 60 * 60 * 1000

/**
 * The check runs at 07:00 UTC. The nightly backup starts at 04:30 UTC, at most 15 minutes late, and
 * retries for up to 40 minutes, so last night's copies are at most about 2.5 hours old by then.
 */
export const MAX_AGE_HOURS = 6

export const UPLOADS = [
  // An encrypted backup of even an empty database is well over 1 KB.
  { prefix: 'daily/', what: 'database backup', minBytes: 1024 },
  // The erasure notes, uploaded every night and after each deletion; an empty list is still a file.
  { prefix: 'erasures/', what: 'erasure notes', minBytes: 1 },
] as const

async function newest(list: Lister, prefix: string): Promise<Listed | null> {
  let best: Listed | null = null
  let cursor: string | undefined
  do {
    const page = await list(prefix, cursor)
    for (const object of page.objects) if (!best || object.uploaded > best.uploaded) best = object
    cursor = page.truncated ? page.cursor : undefined
  } while (cursor)
  return best
}

/** Each problem as a sentence; none when last night's uploads are there. */
export async function findProblems(list: Lister, now: number): Promise<string[]> {
  const problems: string[] = []
  for (const { prefix, what, minBytes } of UPLOADS) {
    const latest = await newest(list, prefix)
    if (!latest) {
      problems.push(`There is no ${what} in quod-backups at all (nothing under ${prefix}).`)
      continue
    }
    const hours = Math.floor((now - latest.uploaded.getTime()) / HOUR)
    if (hours >= MAX_AGE_HOURS) {
      problems.push(`The newest ${what}, ${latest.key}, is ${hours} hours old. A new one should arrive every night around 04:30 UTC.`)
    }
    if (latest.size < minBytes) {
      problems.push(`The newest ${what}, ${latest.key}, is only ${latest.size} bytes.`)
    }
  }
  return problems
}

/**
 * Whether an Authorization header carries the trigger key. No key configured: never. The
 * comparison takes the same time wherever the first difference is.
 */
export function authorized(header: string | null, key: string | undefined): boolean {
  if (!key || key.length < 32 || header === null) return false
  const expected = `Bearer ${key}`
  if (header.length !== expected.length) return false
  let difference = 0
  for (let i = 0; i < expected.length; i++) difference |= header.charCodeAt(i) ^ expected.charCodeAt(i)
  return difference === 0
}

/** A plain-text email as raw MIME, which Cloudflare's send_email binding takes. */
export function alertEmail(options: { from: string; to: string; problems: string[]; test: boolean; now: Date; id: string }): string {
  const { from, to, problems, test, now, id } = options
  const subject = test ? 'Quod backups: test alert' : 'Quod backups need a look'
  const findings = problems.length > 0 ? problems.map((problem) => `- ${problem}`) : ['- Nothing: last night’s backup and erasure notes are both there.']
  const body = [
    ...(test ? ['This is a test of the backup alert, sent on purpose. Below is what the check found today.', ''] : []),
    'The morning check of the quod-backups bucket found:',
    '',
    ...findings,
    '',
    'On optimus: systemctl status quod-backup quod-erasures, and journalctl -u quod-backup --since yesterday.',
    'Setup and restoring: server/README.md, "Backups".',
    '',
    'This check runs every day at 07:00 UTC and writes only when something is wrong.',
  ]
  const headers = [
    `From: Quod backups <${from}>`,
    `To: <${to}>`,
    `Subject: ${subject}`,
    `Date: ${now.toUTCString()}`,
    `Message-ID: <${id}@quod.app>`,
    'MIME-Version: 1.0',
    'Content-Type: text/plain; charset=utf-8',
    'Content-Transfer-Encoding: 8bit',
  ]
  return [...headers, '', ...body, ''].join('\r\n')
}
