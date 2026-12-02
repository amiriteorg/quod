export const ALL = 0x1ff

export function bitCount(n: number): number {
  let count = 0
  let x = n
  while (x) {
    x &= x - 1
    count++
  }
  return count
}

/** Index of a single set bit, 0 for the least-significant bit. */
export function bitIndex(bit: number): number {
  return Math.clz32(bit) ^ 31
}

export function digitBit(digit: number): number {
  return 1 << (digit - 1)
}

export function maskDigits(mask: number): number[] {
  const digits: number[] = []
  let m = mask
  while (m) {
    const bit = m & -m
    digits.push(bitIndex(bit) + 1)
    m ^= bit
  }
  return digits
}

export function rowOf(index: number): number {
  return (index / 9) | 0
}

export function colOf(index: number): number {
  return index % 9
}

export function boxIndex(index: number): number {
  return ((rowOf(index) / 3) | 0) * 3 + ((colOf(index) / 3) | 0)
}

export function sees(a: number, b: number): boolean {
  if (a === b) return false
  return rowOf(a) === rowOf(b) || colOf(a) === colOf(b) || boxIndex(a) === boxIndex(b)
}

function range(n: number): number[] {
  return Array.from({ length: n }, (_, i) => i)
}

export const ROWS: readonly number[][] = range(9).map((r) => range(9).map((c) => r * 9 + c))
export const COLS: readonly number[][] = range(9).map((c) => range(9).map((r) => r * 9 + c))
export const BOXES: readonly number[][] = range(9).map((b) => {
  const br = ((b / 3) | 0) * 3
  const bc = (b % 3) * 3
  const cells: number[] = []
  for (let r = 0; r < 3; r++) {
    for (let c = 0; c < 3; c++) cells.push((br + r) * 9 + (bc + c))
  }
  return cells
})

export const UNITS: readonly number[][] = [...ROWS, ...COLS, ...BOXES]

export function countClues(values: readonly number[]): number {
  let n = 0
  for (const value of values) if (value) n++
  return n
}

export function isCompleteValid(values: readonly number[]): boolean {
  if (values.length !== 81) return false
  for (const unit of UNITS) {
    let mask = 0
    for (const index of unit) {
      const value = values[index] ?? 0
      if (value < 1 || value > 9) return false
      const bit = digitBit(value)
      if (mask & bit) return false
      mask |= bit
    }
  }
  return true
}

export function unitName(unit: readonly number[]): string {
  const row = rowOf(unit[0] ?? 0)
  if (unit.every((index) => rowOf(index) === row)) return `row ${row + 1}`
  const col = colOf(unit[0] ?? 0)
  if (unit.every((index) => colOf(index) === col)) return `column ${col + 1}`
  return `box ${boxIndex(unit[0] ?? 0) + 1}`
}

export function combinations<T>(items: readonly T[], k: number): T[][] {
  const out: T[][] = []
  const current: T[] = []
  const walk = (start: number) => {
    if (current.length === k) {
      out.push(current.slice())
      return
    }
    for (let i = start; i < items.length; i++) {
      current.push(items[i] as T)
      walk(i + 1)
      current.pop()
    }
  }
  walk(0)
  return out
}
