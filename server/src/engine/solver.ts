import { ALL, boxIndex, colOf, rowOf } from './bits.ts'

/**
 * Count solutions, stopping once `limit` is reached.
 * A return of 0 means unsolvable, 1 means unique, and `limit` means "at least this many".
 */
export function countSolutions(input: readonly number[], limit = 2): number {
  const rowUsed = new Uint16Array(9)
  const colUsed = new Uint16Array(9)
  const boxUsed = new Uint16Array(9)
  const empty: number[] = []

  for (let index = 0; index < 81; index++) {
    const value = input[index] ?? 0
    const row = rowOf(index)
    const col = colOf(index)
    const box = boxIndex(index)
    if (value) {
      if (value < 1 || value > 9) return 0
      const bit = 1 << (value - 1)
      if (rowUsed[row] & bit || colUsed[col] & bit || boxUsed[box] & bit) return 0
      rowUsed[row] |= bit
      colUsed[col] |= bit
      boxUsed[box] |= bit
    } else {
      empty.push(index)
    }
  }

  const total = empty.length

  const search = (filled: number): number => {
    if (filled === total) return 1

    let bestAt = filled
    let bestMask = 0
    let bestCount = 10

    for (let i = filled; i < total; i++) {
      const cell = empty[i] as number
      const row = rowOf(cell)
      const col = colOf(cell)
      const box = boxIndex(cell)
      const candidates = ALL & ~(rowUsed[row] | colUsed[col] | boxUsed[box])
      let count = 0
      let mask = candidates
      while (mask) {
        mask &= mask - 1
        count++
      }
      if (count < bestCount) {
        bestCount = count
        bestMask = candidates
        bestAt = i
        if (count < 2) break
      }
    }

    if (bestCount === 0) return 0

    const swapped = empty[filled] as number
    empty[filled] = empty[bestAt] as number
    empty[bestAt] = swapped

    const cell = empty[filled] as number
    const row = rowOf(cell)
    const col = colOf(cell)
    const box = boxIndex(cell)
    let found = 0
    let mask = bestMask

    while (mask) {
      const bit = mask & -mask
      mask ^= bit
      rowUsed[row] |= bit
      colUsed[col] |= bit
      boxUsed[box] |= bit
      found += search(filled + 1)
      rowUsed[row] ^= bit
      colUsed[col] ^= bit
      boxUsed[box] ^= bit
      if (found >= limit) break
    }

    empty[bestAt] = empty[filled] as number
    empty[filled] = swapped
    return found
  }

  return search(0)
}
