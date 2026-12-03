/**
 * quod-watch: every morning, check that last night's backup and erasure notes reached the
 * quod-backups bucket, and email the owner when they did not. It runs on Cloudflare, not on optimus,
 * so it also notices when optimus itself is down. See server/README.md, "Backups".
 */

import { EmailMessage } from 'cloudflare:email'
import { alertEmail, findProblems, type Lister } from './check.ts'

type Env = {
  BACKUPS: R2Bucket
  MAIL: SendEmail
  /** The sender, an address on a zone with Cloudflare Email Routing. */
  FROM: string
  /** The owner's verified Email Routing destination; a secret, so it stays out of the repository. */
  TO: string
  /** "yes" sends the email even when nothing is wrong, to test the alert path. */
  TEST_ALERT?: string
}

function lister(bucket: R2Bucket): Lister {
  return async (prefix, cursor) => {
    const page = await bucket.list({ prefix, cursor })
    return {
      objects: page.objects.map((object) => ({ key: object.key, uploaded: object.uploaded, size: object.size })),
      truncated: page.truncated,
      cursor: page.truncated ? page.cursor : undefined,
    }
  }
}

export default {
  async scheduled(_controller: ScheduledController, env: Env): Promise<void> {
    let problems: string[]
    try {
      problems = await findProblems(lister(env.BACKUPS), Date.now())
    } catch (error) {
      problems = [`The check could not read the bucket: ${error instanceof Error ? error.message : String(error)}.`]
    }
    const test = env.TEST_ALERT === 'yes'
    if (problems.length === 0 && !test) {
      console.log('quod-watch: backups ok')
      return
    }
    const raw = alertEmail({ from: env.FROM, to: env.TO, problems, test, now: new Date(), id: crypto.randomUUID() })
    await env.MAIL.send(new EmailMessage(env.FROM, env.TO, raw))
    console.log(`quod-watch: emailed ${problems.length} problem(s)${test ? ' (test)' : ''}`)
  },
}
