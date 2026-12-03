/** Error codes, their HTTP statuses, JSON responses and bounded body reading. */

export const MAX_BODY_BYTES = 16 * 1024
export const MAX_AVATAR_BYTES = 256 * 1024

const ERRORS = {
  bad_request: [400, 'The request is malformed.'],
  invalid_username: [400, 'Usernames are 3 to 20 characters: letters, digits, _ and . (not at either end).'],
  weak_password: [400, 'Passwords are 8 to 128 characters.'],
  invalid_profile: [400, 'Ids are 1 to 32 characters of a-z, 0-9 and -, with at most 3 showcase stickers and an 80-character bio.'],
  invalid_image: [400, 'Avatars must be a JPEG, PNG or WebP image up to 256 KB and 1024 pixels a side.'],
  self: [400, 'You cannot do that to yourself.'],
  invalid_solution: [400, 'That grid does not solve the puzzle.'],
  implausible_time: [400, 'That time is not plausible.'],
  future_date: [400, 'That date has not happened yet.'],
  unauthorized: [401, 'Sign in to continue.'],
  invalid_credentials: [401, 'Wrong username or password.'],
  // The shipping apps show the message of a code they do not know, so it is written for players.
  suspended: [403, 'This account is suspended. If you think that is a mistake, write to hello@quod.app.'],
  not_found: [404, 'Not found.'],
  method_not_allowed: [405, 'That method is not allowed here.'],
  username_taken: [409, 'That username is taken.'],
  conflict: [409, 'Another device changed this first. Sync, then try again.'],
  payload_too_large: [413, 'The request body is too large.'],
  rate_limited: [429, 'Too many requests. Try again later.'],
  internal: [500, 'Something went wrong.'],
} as const satisfies Record<string, readonly [number, string]>

export type ErrorCode = keyof typeof ERRORS

export class HttpError extends Error {
  readonly code: ErrorCode
  readonly status: number
  readonly headers: Record<string, string>

  constructor(code: ErrorCode, message?: string, headers: Record<string, string> = {}) {
    super(message ?? ERRORS[code][1])
    this.code = code
    this.status = ERRORS[code][0]
    this.headers = headers
  }
}

const BASE_HEADERS = {
  'Cache-Control': 'no-store',
  'X-Content-Type-Options': 'nosniff',
}

export function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...BASE_HEADERS, 'Content-Type': 'application/json; charset=utf-8', ...headers },
  })
}

export function empty(status: 202 | 204, headers: Record<string, string> = {}): Response {
  return new Response(null, { status, headers: { ...BASE_HEADERS, ...headers } })
}

export function errorResponse(error: HttpError): Response {
  return json(error.status, { error: { code: error.code, message: error.message } }, error.headers)
}

/** Reject early when the declared length is already over the limit. */
export function assertDeclaredSize(req: Request, maxBytes: number = MAX_BODY_BYTES): void {
  const declared = req.headers.get('content-length')
  if (declared !== null && Number(declared) > maxBytes) throw new HttpError('payload_too_large')
}

async function readCapped(body: ReadableStream<Uint8Array>, maxBytes: number = MAX_BODY_BYTES): Promise<Uint8Array> {
  const reader = body.getReader()
  const chunks: Uint8Array[] = []
  let size = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    size += value.byteLength
    if (size > maxBytes) {
      await reader.cancel()
      throw new HttpError('payload_too_large')
    }
    chunks.push(value)
  }
  const out = new Uint8Array(size)
  let offset = 0
  for (const chunk of chunks) {
    out.set(chunk, offset)
    offset += chunk.byteLength
  }
  return out
}

/** Read raw binary request bytes, enforcing `maxBytes` even without Content-Length. */
export async function readBinary(req: Request, maxBytes: number): Promise<Uint8Array> {
  assertDeclaredSize(req, maxBytes)
  if (!req.body) throw new HttpError('bad_request', 'A request body is required.')
  return readCapped(req.body, maxBytes)
}

/** Read the body as a JSON object, enforcing the size cap even without a Content-Length. */
export async function readObject(req: Request): Promise<Record<string, unknown>> {
  assertDeclaredSize(req)
  if (!req.body) throw new HttpError('bad_request', 'A JSON body is required.')
  const bytes = await readCapped(req.body)
  let parsed: unknown
  try {
    parsed = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes))
  } catch {
    throw new HttpError('bad_request', 'The body is not valid JSON.')
  }
  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    throw new HttpError('bad_request', 'The body must be a JSON object.')
  }
  return parsed as Record<string, unknown>
}

/**
 * What the logs say about an unexpected error: its class and, for SQLite, its result code (for
 * example "SQLiteError SQLITE_BUSY"). Never the message or stack, which can quote request data.
 */
export function errorClass(error: unknown): string {
  if (!(error instanceof Error)) return typeof error
  const code = 'code' in error && typeof error.code === 'string' && /^[A-Z0-9_]{1,40}$/.test(error.code) ? ` ${error.code}` : ''
  return `${error.name}${code}`
}
