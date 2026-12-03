/**
 * quod-watch: every morning, check that last night's backup and erasure notes reached the
 * quod-backups bucket, and email the owner when they did not. It runs on Cloudflare, not on optimus,
 * so it also notices when optimus itself is down. See server/README.md, "Backups".
 */

import { EmailMessage } from 'cloudflare:email'
import { alertEmail, authorized, findProblems, type Lister } from './check.ts'

type Env = {
  BACKUPS: R2Bucket
  MAIL: SendEmail
  /** The sender, an address on a zone with Cloudflare Email Routing. */
  FROM: string
  /** The owner's verified Email Routing destination; a secret, so it stays out of the repository. */
  TO: string
  /** A secret that lets a POST run the check now (see fetch below). */
  TRIGGER_KEY?: string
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

/** Run the check; email when something is wrong, or always when `test`. A failed send throws. */
async function check(env: Env, test: boolean): Promise<{ problems: string[]; emailed: boolean }> {
  let problems: string[]
  try {
    problems = await findProblems(lister(env.BACKUPS), Date.now())
  } catch (error) {
    problems = [`The check could not read the bucket: ${error instanceof Error ? error.message : String(error)}.`]
  }
  if (problems.length === 0 && !test) {
    console.log('quod-watch: backups ok')
    return { problems, emailed: false }
  }
  const raw = alertEmail({ from: env.FROM, to: env.TO, problems, test, now: new Date(), id: crypto.randomUUID() })
  await env.MAIL.send(new EmailMessage(env.FROM, env.TO, raw))
  console.log(`quod-watch: emailed ${problems.length} problem(s)${test ? ' (test)' : ''}`)
  return { problems, emailed: true }
}

export default {
  async scheduled(_controller: ScheduledController, env: Env): Promise<void> {
    await check(env, false)
  },

  /**
   * Run the check now and answer with what happened, including a failed send. Only for testing
   * the alert path: the Worker has no URL unless workers_dev is turned on for the test, and
   * anything without `Authorization: Bearer <TRIGGER_KEY>` gets a 404. `?test=yes` emails even
   * when nothing is wrong.
   */
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method !== 'POST' || !authorized(request.headers.get('Authorization'), env.TRIGGER_KEY)) {
      return new Response('Not found', { status: 404 })
    }
    const test = new URL(request.url).searchParams.get('test') === 'yes'
    try {
      return Response.json(await check(env, test))
    } catch (error) {
      const message = error instanceof Error ? `${error.name}: ${error.message}` : String(error)
      return Response.json({ error: message }, { status: 500 })
    }
  },
}
