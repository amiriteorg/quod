/** Image fixtures: a real JPEG, and builders for PNG, JPEG and WebP headers of any claimed size. */

import { deflateSync } from 'node:zlib'

/** A real 4×3 JPEG written by Apple ImageIO (JFIF, Exif and Photoshop segments, then SOF0). */
export const REAL_JPEG = Uint8Array.from(Buffer.from('/9j/4AAQSkZJRgABAQAASABIAAD/4QBMRXhpZgAATU0AKgAAAAgAAYdpAAQAAAABAAAAGgAAAAAAA6ABAAMAAAABAAEAAKACAAQAAAABAAAABKADAAQAAAABAAAAAwAAAAD/7QA4UGhvdG9zaG9wIDMuMAA4QklNBAQAAAAAAAA4QklNBCUAAAAAABDUHYzZjwCyBOmACZjs+EJ+/8AAEQgAAwAEAwEiAAIRAQMRAf/EAB8AAAEFAQEBAQEBAAAAAAAAAAABAgMEBQYHCAkKC//EALUQAAIBAwMCBAMFBQQEAAABfQECAwAEEQUSITFBBhNRYQcicRQygZGhCCNCscEVUtHwJDNicoIJChYXGBkaJSYnKCkqNDU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6g4SFhoeIiYqSk5SVlpeYmZqio6Slpqeoqaqys7S1tre4ubrCw8TFxsfIycrS09TV1tfY2drh4uPk5ebn6Onq8fLz9PX29/j5+v/EAB8BAAMBAQEBAQEBAQEAAAAAAAABAgMEBQYHCAkKC//EALURAAIBAgQEAwQHBQQEAAECdwABAgMRBAUhMQYSQVEHYXETIjKBCBRCkaGxwQkjM1LwFWJy0QoWJDThJfEXGBkaJicoKSo1Njc4OTpDREVGR0hJSlNUVVZXWFlaY2RlZmdoaWpzdHV2d3h5eoKDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uLj5OXm5+jp6vLz9PX29/j5+v/bAEMAAgICAgICAwICAwUDAwMFBgUFBQUGCAYGBgYGCAoICAgICAgKCgoKCgoKCgwMDAwMDA4ODg4ODw8PDw8PDw8PD//bAEMBAgICBAQEBwQEBxALCQsQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEP/dAAQAAf/aAAwDAQACEQMRAD8A+KvEGsar4d0/w4dGu5LY3+lwzTkMSZJIpJLVGJbPIhhjT6KO+SeZ/wCE78X/APQVm/Mf4VqeOv8AkH+Ef+wMv/pXc159X5Jm2eY2OKqpV5W5pfafd+ZjnFWdPF1qdNtRUpJJaJJN2SXZH//Z', 'base64'))

function concat(...parts: Uint8Array[]): Uint8Array {
  const out = new Uint8Array(parts.reduce((size, part) => size + part.byteLength, 0))
  let offset = 0
  for (const part of parts) {
    out.set(part, offset)
    offset += part.byteLength
  }
  return out
}

/** REAL_JPEG with its SOF0 frame size rewritten (the scan data is left as is). */
export function jpegClaiming(width: number, height: number): Uint8Array {
  const bytes = REAL_JPEG.slice()
  for (let i = 2; i + 8 < bytes.length; i++) {
    if (bytes[i] === 0xff && bytes[i + 1] === 0xc0) {
      const view = new DataView(bytes.buffer)
      view.setUint16(i + 5, height)
      view.setUint16(i + 7, width)
      return bytes
    }
  }
  throw new Error('no SOF0 in fixture')
}

/** REAL_JPEG with a COM (comment) segment holding `payload` right after SOI. */
export function jpegWithComment(payload: Uint8Array): Uint8Array {
  const header = new Uint8Array([0xff, 0xfe, 0, 0])
  new DataView(header.buffer).setUint16(2, payload.byteLength + 2)
  return concat(REAL_JPEG.subarray(0, 2), header, payload, REAL_JPEG.subarray(2))
}

function crc32(bytes: Uint8Array): number {
  let crc = 0xffffffff
  for (const byte of bytes) {
    let c = (crc ^ byte) & 0xff
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    crc = (crc >>> 8) ^ c
  }
  return (crc ^ 0xffffffff) >>> 0
}

export function pngChunk(type: string, data: Uint8Array): Uint8Array {
  const out = new Uint8Array(12 + data.byteLength)
  const view = new DataView(out.buffer)
  view.setUint32(0, data.byteLength)
  out.set(new TextEncoder().encode(type), 4)
  out.set(data, 8)
  view.setUint32(8 + data.byteLength, crc32(out.subarray(4, 8 + data.byteLength)))
  return out
}

export const PNG_SIGNATURE = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])

export function pngHeader(width: number, height: number): Uint8Array {
  const ihdr = new Uint8Array(13)
  const view = new DataView(ihdr.buffer)
  view.setUint32(0, width)
  view.setUint32(4, height)
  ihdr[8] = 1 // bit depth
  ihdr[9] = 0 // greyscale
  return pngChunk('IHDR', ihdr)
}

/** A complete 1-bit greyscale PNG. All-black pixels compress about 8,000:1: 40000² is ~190 KB. */
export function png(width: number, height: number): Uint8Array {
  const pixels = deflateSync(new Uint8Array((1 + Math.ceil(width / 8)) * height), { level: 9 })
  return concat(PNG_SIGNATURE, pngHeader(width, height), pngChunk('IDAT', pixels), pngChunk('IEND', new Uint8Array()))
}

function riff(chunkType: string, payload: Uint8Array): Uint8Array {
  const padded = payload.byteLength % 2 ? concat(payload, new Uint8Array(1)) : payload
  const out = new Uint8Array(20 + padded.byteLength)
  const view = new DataView(out.buffer)
  out.set(new TextEncoder().encode('RIFF'), 0)
  view.setUint32(4, 12 + padded.byteLength, true)
  out.set(new TextEncoder().encode('WEBP'), 8)
  out.set(new TextEncoder().encode(chunkType), 12)
  view.setUint32(16, payload.byteLength, true)
  out.set(padded, 20)
  return out
}

/** Lossy WebP header: frame tag, start code, 14-bit width and height. */
export function webpVp8(width: number, height: number): Uint8Array {
  const payload = new Uint8Array(18)
  payload.set([0x30, 0x01, 0x00, 0x9d, 0x01, 0x2a])
  const view = new DataView(payload.buffer)
  view.setUint16(6, width & 0x3fff, true)
  view.setUint16(8, height & 0x3fff, true)
  return riff('VP8 ', payload)
}

/** Lossless WebP header: signature 0x2f, then 14-bit width-1 and height-1. */
export function webpVp8l(width: number, height: number): Uint8Array {
  const payload = new Uint8Array(10)
  payload[0] = 0x2f
  const bits = ((width - 1) & 0x3fff) | (((height - 1) & 0x3fff) << 14)
  new DataView(payload.buffer).setUint32(1, bits >>> 0, true)
  return riff('VP8L', payload)
}

/** Extended WebP header: flags, then 24-bit canvas width-1 and height-1. */
export function webpVp8x(width: number, height: number): Uint8Array {
  const payload = new Uint8Array(10)
  const w = width - 1
  const h = height - 1
  payload.set([w & 255, (w >> 8) & 255, (w >> 16) & 255, h & 255, (h >> 8) & 255, (h >> 16) & 255], 4)
  return riff('VP8X', payload)
}
