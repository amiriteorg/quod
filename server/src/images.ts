/**
 * Avatar images: the type from the bytes (never from Content-Type) and the pixel size from the
 * header, so a small file that decodes to an enormous bitmap (a decompression bomb) is refused.
 * Nothing is decoded here; only the container structure up to the dimensions is read.
 */

export type ImageType = 'image/jpeg' | 'image/png' | 'image/webp'
export type ImageInfo = { type: ImageType; width: number; height: number }

/** Largest width or height accepted. The app uploads at most 320 px a side. */
export const MAX_IMAGE_SIDE = 1024

type Size = { width: number; height: number }

const PNG_SIGNATURE = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]

function startsWith(bytes: Uint8Array, prefix: readonly number[], at = 0): boolean {
  return prefix.every((byte, index) => bytes[at + index] === byte)
}

function ascii(bytes: Uint8Array, at: number, length: number): string {
  return String.fromCharCode(...bytes.subarray(at, at + length))
}

/** PNG: IHDR (13 bytes) must be the first chunk and IEND the last, ending the file exactly. */
function pngSize(bytes: Uint8Array, view: DataView): Size | null {
  let size: Size | null = null
  let offset = 8
  while (offset + 12 <= bytes.byteLength) {
    const length = view.getUint32(offset)
    const type = ascii(bytes, offset + 4, 4)
    const end = offset + 12 + length
    if (end > bytes.byteLength) return null
    if (size === null) {
      if (type !== 'IHDR' || length !== 13) return null
      size = { width: view.getUint32(offset + 8), height: view.getUint32(offset + 12) }
    } else if (type === 'IHDR') {
      return null
    }
    if (type === 'IEND') return length === 0 && end === bytes.byteLength ? size : null
    offset = end
  }
  return null
}

/** Start-of-frame markers C0–CF, except C4 (DHT), C8 (reserved) and CC (DAC). */
function isStartOfFrame(marker: number): boolean {
  return marker >= 0xc0 && marker <= 0xcf && marker !== 0xc4 && marker !== 0xc8 && marker !== 0xcc
}

/**
 * JPEG: walk the marker segments after SOI to the first start-of-frame and read its size. A scan
 * (SOS) or end (EOI) before any frame header, or a segment running past the end, is malformed.
 * Data after the primary image (such as an MPF gain map from an HDR-capable iPhone) is not read.
 */
function jpegSize(bytes: Uint8Array, view: DataView): Size | null {
  let offset = 2
  while (offset + 4 <= bytes.byteLength) {
    if (bytes[offset] !== 0xff) return null
    let marker = bytes[offset + 1] ?? 0
    // Any marker may be preceded by fill bytes (0xFF).
    while (marker === 0xff && offset + 2 < bytes.byteLength) {
      offset++
      marker = bytes[offset + 1] ?? 0
    }
    offset += 2
    // Markers without a length: TEM and RST0–7. A second SOI, a scan or the end come too early.
    if (marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) continue
    if (marker === 0xd8 || marker === 0xd9 || marker === 0xda || marker === 0x00) return null
    if (offset + 2 > bytes.byteLength) return null
    const length = view.getUint16(offset)
    if (length < 2 || offset + length > bytes.byteLength) return null
    if (isStartOfFrame(marker)) {
      // length, precision (1), height (2), width (2), components (1), ...
      if (length < 8) return null
      return { width: view.getUint16(offset + 5), height: view.getUint16(offset + 3) }
    }
    offset += length
  }
  return null
}

/** WebP: one RIFF container exactly the file's size, opening with a VP8, VP8L or VP8X chunk. */
function webpSize(bytes: Uint8Array, view: DataView): Size | null {
  if (bytes.byteLength < 30 || view.getUint32(4, true) + 8 !== bytes.byteLength) return null
  const chunk = ascii(bytes, 12, 4)
  const chunkSize = view.getUint32(16, true)
  if (20 + chunkSize > bytes.byteLength) return null
  switch (chunk) {
    case 'VP8 ': {
      // Frame tag (3 bytes, bit 0 clear on a key frame), start code 9D 01 2A, 14-bit sizes.
      if (chunkSize < 10 || ((bytes[20] ?? 1) & 1) !== 0 || !startsWith(bytes, [0x9d, 0x01, 0x2a], 23)) return null
      return { width: view.getUint16(26, true) & 0x3fff, height: view.getUint16(28, true) & 0x3fff }
    }
    case 'VP8L': {
      // Signature 0x2F, then 14-bit width-1, 14-bit height-1, alpha bit and a 3-bit version (0).
      if (chunkSize < 5 || bytes[20] !== 0x2f) return null
      const bits = view.getUint32(21, true)
      if (bits >>> 29 !== 0) return null
      return { width: (bits & 0x3fff) + 1, height: ((bits >>> 14) & 0x3fff) + 1 }
    }
    case 'VP8X': {
      // Flags and 3 reserved bytes, then 24-bit canvas width-1 and height-1.
      if (chunkSize < 10) return null
      const width = 1 + ((bytes[24] ?? 0) | ((bytes[25] ?? 0) << 8) | ((bytes[26] ?? 0) << 16))
      const height = 1 + ((bytes[27] ?? 0) | ((bytes[28] ?? 0) << 8) | ((bytes[29] ?? 0) << 16))
      return { width, height }
    }
    default:
      return null
  }
}

/** The type and pixel size of a well-formed JPEG, PNG or WebP image, or null. */
export function imageInfo(bytes: Uint8Array): ImageInfo | null {
  if (bytes.byteLength < 12) return null
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  let type: ImageType
  let size: Size | null
  if (startsWith(bytes, [0xff, 0xd8, 0xff])) {
    type = 'image/jpeg'
    size = jpegSize(bytes, view)
  } else if (startsWith(bytes, PNG_SIGNATURE)) {
    type = 'image/png'
    size = pngSize(bytes, view)
  } else if (ascii(bytes, 0, 4) === 'RIFF' && ascii(bytes, 8, 4) === 'WEBP') {
    type = 'image/webp'
    size = webpSize(bytes, view)
  } else {
    return null
  }
  return size ? { type, ...size } : null
}

/** An image acceptable as an avatar: well formed, and 1 to MAX_IMAGE_SIDE pixels a side. */
export function avatarImage(bytes: Uint8Array): ImageInfo | null {
  const info = imageInfo(bytes)
  if (!info) return null
  const fits = (side: number) => side >= 1 && side <= MAX_IMAGE_SIDE
  return fits(info.width) && fits(info.height) ? info : null
}
