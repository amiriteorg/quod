/** Calendar days as `YYYY-MM-DD` strings, compared by whole UTC day numbers. */

export const HOUR_MS = 3_600_000
export const DAY_MS = 24 * HOUR_MS
const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/

/** The day number (days since 1970-01-01) of a valid calendar date, or null. */
export function dayNumber(input: unknown): number | null {
  if (typeof input !== 'string') return null
  const match = ISO_DATE.exec(input)
  if (!match) return null
  const [, year, month, day] = match.map(Number)
  if (year === undefined || month === undefined || day === undefined) return null
  const ms = Date.UTC(year, month - 1, day)
  const back = new Date(ms)
  if (back.getUTCFullYear() !== year || back.getUTCMonth() !== month - 1 || back.getUTCDate() !== day) {
    return null
  }
  return ms / DAY_MS
}

export function isDate(input: unknown): input is string {
  return dayNumber(input) !== null
}

export function utcDayNumber(nowMs: number): number {
  return Math.floor(nowMs / DAY_MS)
}

export function utcDate(nowMs: number): string {
  return new Date(nowMs).toISOString().slice(0, 10)
}
