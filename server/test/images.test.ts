import { Database } from 'bun:sqlite'
import { afterEach, describe, expect, test } from 'bun:test'
import { mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { openDatabase } from '../src/db.ts'
import { avatarImage, MAX_IMAGE_SIDE } from '../src/images.ts'
import { expectError, setup } from './helpers.ts'
import {
  jpegClaiming,
  png,
  PNG_SIGNATURE,
  pngChunk,
  pngHeader,
  REAL_JPEG,
  webpVp8,
  webpVp8l,
  webpVp8x,
} from './images.ts'

const concat = (...parts: Uint8Array[]) => Uint8Array.from(parts.flatMap((part) => [...part]))

describe('avatar image checks', () => {
  test('reads the type and size of real and well-formed images', () => {
    expect(avatarImage(REAL_JPEG)).toEqual({ type: 'image/jpeg', width: 4, height: 3 })
    expect(avatarImage(png(4, 3))).toEqual({ type: 'image/png', width: 4, height: 3 })
    expect(avatarImage(webpVp8(4, 3))).toEqual({ type: 'image/webp', width: 4, height: 3 })
    expect(avatarImage(webpVp8l(4, 3))).toEqual({ type: 'image/webp', width: 4, height: 3 })
    expect(avatarImage(webpVp8x(4, 3))).toEqual({ type: 'image/webp', width: 4, height: 3 })
  })

  test(`accepts up to ${MAX_IMAGE_SIDE} pixels a side and refuses anything larger`, () => {
    expect(MAX_IMAGE_SIDE).toBe(1024)
    expect(avatarImage(jpegClaiming(1024, 1024))?.width).toBe(1024)
    expect(avatarImage(png(1024, 1024))?.height).toBe(1024)
    expect(avatarImage(webpVp8x(1024, 1024))?.width).toBe(1024)
    for (const bytes of [
      jpegClaiming(1025, 10),
      jpegClaiming(10, 1025),
      jpegClaiming(40_000, 40_000),
      png(1025, 1),
      png(40_000, 40_000),
      webpVp8(1025, 1),
      webpVp8l(1, 16_384),
      webpVp8x(16_777_216, 1),
    ]) {
      expect(avatarImage(bytes)).toBeNull()
    }
  })

  test('refuses zero-sized images', () => {
    expect(avatarImage(jpegClaiming(0, 3))).toBeNull()
    expect(avatarImage(jpegClaiming(4, 0))).toBeNull()
    expect(avatarImage(png(0, 3))).toBeNull()
  })

  test('refuses malformed JPEG', () => {
    const magicOnly = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01, 0xff, 0xd9])
    const html = concat(new Uint8Array([0xff, 0xd8, 0xff, 0xe0]), new TextEncoder().encode('<html><script>alert(1)</script>'))
    const sofIndex = REAL_JPEG.findIndex((byte, i) => byte === 0xff && REAL_JPEG[i + 1] === 0xc0)
    const scanFirst = concat(REAL_JPEG.subarray(0, 2), new Uint8Array([0xff, 0xda, 0x00, 0x02]), REAL_JPEG.subarray(2))
    for (const bytes of [magicOnly, html, REAL_JPEG.subarray(0, sofIndex + 6), scanFirst, REAL_JPEG.subarray(0, 40)]) {
      expect(avatarImage(bytes)).toBeNull()
    }
  })

  test('refuses malformed PNG: IHDR must come first and IEND last', () => {
    const good = png(4, 3)
    const ihdr = pngHeader(4, 3)
    const iend = pngChunk('IEND', new Uint8Array())
    const idat = pngChunk('IDAT', new Uint8Array([0x78, 0x9c, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01]))
    const shortIhdr = pngChunk('IHDR', new Uint8Array(12))
    const overlong = good.slice()
    new DataView(overlong.buffer).setUint32(8 + 25, 0xffff_fff0)
    for (const bytes of [
      good.subarray(0, good.byteLength - 12),
      concat(good, new Uint8Array([0])),
      concat(good, iend),
      concat(PNG_SIGNATURE, idat, ihdr, iend),
      concat(PNG_SIGNATURE, shortIhdr, idat, iend),
      concat(PNG_SIGNATURE, ihdr, ihdr, idat, iend),
      overlong,
      concat(PNG_SIGNATURE, ihdr),
    ]) {
      expect(avatarImage(bytes)).toBeNull()
    }
  })

  test('refuses malformed WebP', () => {
    const wrongSize = webpVp8l(4, 3)
    new DataView(wrongSize.buffer).setUint32(4, 1000, true)
    const unknownChunk = webpVp8l(4, 3)
    unknownChunk.set(new TextEncoder().encode('VP8Q'), 12)
    const badStartCode = webpVp8(4, 3)
    badStartCode[23] = 0
    const badSignature = webpVp8l(4, 3)
    badSignature[20] = 0
    const chunkTooLong = webpVp8x(4, 3)
    new DataView(chunkTooLong.buffer).setUint32(16, 1000, true)
    for (const bytes of [wrongSize, unknownChunk, badStartCode, badSignature, chunkTooLong, webpVp8(4, 3).subarray(0, 24)]) {
      expect(avatarImage(bytes)).toBeNull()
    }
  })
})

describe('PUT /me/avatar', () => {
  const put = (h: ReturnType<typeof setup>, token: string, body: Uint8Array) =>
    h.app(new Request('http://test/v1/me/avatar', { method: 'PUT', headers: { Authorization: `Bearer ${token}` }, body }))

  test('refuses a decompression bomb and oversized or malformed images with invalid_image', async () => {
    const h = setup()
    const { token } = await h.register('ada')
    const bomb = png(40_000, 40_000)
    expect(bomb.byteLength).toBeLessThan(256 * 1024)
    for (const body of [bomb, jpegClaiming(2048, 2048), webpVp8x(5000, 5000), REAL_JPEG.subarray(0, 40)]) {
      const reply = await put(h, token, body)
      const text = await reply.text()
      expectError({ status: reply.status, body: JSON.parse(text), headers: reply.headers, text }, 400, 'invalid_image')
    }
    expect(h.db.query('SELECT COUNT(*) AS n FROM avatars').get()).toEqual({ n: 0 })
    expect((await put(h, token, REAL_JPEG)).status).toBe(200)
  })
})

describe('scan-avatars tool', () => {
  const dirs: string[] = []
  afterEach(() => {
    for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
  })

  function seeded(): string {
    const dir = mkdtempSync(join(tmpdir(), 'quod-scan-'))
    dirs.push(dir)
    const path = join(dir, 'quod.sqlite')
    const db = openDatabase(path)
    const user = db.query(
      `INSERT INTO users (username, password_hash, joined, created_at, avatar_sticker, avatar_color, showcase, tint, stats, avatar_version)
       VALUES (?, 'x', '2026-12-01', 0, 'pencil', 'tangerine', '[]', 'tangerine', '{}', 'v1') RETURNING id`,
    )
    const avatar = db.query('INSERT INTO avatars (user_id, type, image) VALUES (?, ?, ?)')
    for (const [name, type, image] of [
      ['ada', 'image/jpeg', REAL_JPEG],
      ['bomber', 'image/png', png(40_000, 40_000)],
      ['junk', 'image/jpeg', new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 4, 5, 6, 7, 8])],
    ] as const) {
      const { id } = user.get(name) as { id: number }
      avatar.run(id, type, image)
    }
    db.close()
    return path
  }

  const scan = (...args: string[]) => {
    const run = Bun.spawnSync(['bun', 'run', 'src/tools/scan-avatars.ts', ...args], { cwd: join(import.meta.dir, '..') })
    return { code: run.exitCode, out: run.stdout.toString(), err: run.stderr.toString() }
  }

  test('lists the avatars that fail the check, and changes nothing without --clear', () => {
    const path = seeded()
    const listed = scan(path)
    expect(listed.code).toBe(0)
    expect(listed.out).toContain('bomber')
    expect(listed.out).toContain('40000x40000')
    expect(listed.out).toContain('junk')
    expect(listed.out).not.toContain('ada')
    expect(listed.out).toContain('2 of 3 avatars fail')
    const db = new Database(path, { readonly: true })
    expect(db.query('SELECT COUNT(*) AS n FROM avatars').get()).toEqual({ n: 3 })
    db.close()
  })

  test('--clear removes the failing avatars and their versions, and keeps the rest', () => {
    const path = seeded()
    const cleared = scan(path, '--clear')
    expect(cleared.code).toBe(0)
    expect(cleared.out).toContain('Cleared 2')
    const db = new Database(path, { readonly: true })
    expect(
      db.query('SELECT u.username, u.avatar_version, a.type FROM users u LEFT JOIN avatars a ON a.user_id = u.id ORDER BY u.username').all(),
    ).toEqual([
      { username: 'ada', avatar_version: 'v1', type: 'image/jpeg' },
      { username: 'bomber', avatar_version: null, type: null },
      { username: 'junk', avatar_version: null, type: null },
    ])
    db.close()
    expect(scan(path).out).toContain('0 of 1 avatars fail')
  })

  test('refuses a database that is not at this server schema version', () => {
    const dir = mkdtempSync(join(tmpdir(), 'quod-scan-'))
    dirs.push(dir)
    const path = join(dir, 'old.sqlite')
    new Database(path, { create: true }).close()
    const result = scan(path)
    expect(result.code).toBe(2)
    expect(result.err).toContain('schema')
  })
})
