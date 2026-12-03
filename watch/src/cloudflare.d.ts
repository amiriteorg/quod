// The few Workers runtime types src/index.ts uses, so it type-checks without a types package.

declare module 'cloudflare:email' {
  export class EmailMessage {
    constructor(from: string, to: string, raw: string)
  }
}

interface R2Object {
  key: string
  uploaded: Date
  size: number
}

interface R2Objects {
  objects: R2Object[]
  truncated: boolean
  cursor?: string
}

interface R2Bucket {
  list(options: { prefix?: string; cursor?: string }): Promise<R2Objects>
}

interface SendEmail {
  send(message: import('cloudflare:email').EmailMessage): Promise<void>
}

interface ScheduledController {
  readonly scheduledTime: number
  readonly cron: string
}
