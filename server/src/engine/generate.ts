import { countClues, isCompleteValid } from './bits.ts'
import { grade, type Difficulty, type Technique } from './grader.ts'
import { hashString, mulberry32, shuffle, type Rng } from './rng.ts'
import { countSolutions } from './solver.ts'

/**
 * Puzzles are composed on the device. A date (or any other string) seeds a
 * mulberry32 stream, so every player on this version gets the same daily
 * without a server. The full grid is a band/stack/digit morph of one valid
 * base, then clues are removed while a solution count of 1 is preserved.
 * Each candidate is graded by the hardest technique a human solver needs.
 */

const BASE: readonly number[] = [
  1, 2, 3, 4, 5, 6, 7, 8, 9, 4, 5, 6, 7, 8, 9, 1, 2, 3, 7, 8, 9, 1, 2, 3, 4, 5, 6, 2, 3, 4, 5, 6, 7,
  8, 9, 1, 5, 6, 7, 8, 9, 1, 2, 3, 4, 8, 9, 1, 2, 3, 4, 5, 6, 7, 3, 4, 5, 6, 7, 8, 9, 1, 2, 6, 7, 8, 9,
  1, 2, 3, 4, 5, 9, 1, 2, 3, 4, 5, 6, 7, 8,
]

/** Reject puzzles that are still too full to feel like the requested level. */
const MAX_CLUES: Record<Difficulty, number> = {
  easy: 50,
  medium: 38,
  hard: 32,
}

const GENERATOR = 'sudoku-v1'

export type Generated = {
  puzzle: number[]
  solution: number[]
  difficulty: Difficulty
  technique: Technique | null
  clues: number
  seed: string
}

const cache = new Map<string, Generated>()

export function generate(seed: string, difficulty: Difficulty): Generated {
  const key = `${GENERATOR}|${difficulty}|${seed}`
  const cached = cache.get(key)
  if (cached) return copyGenerated(cached)

  // Match Generator.swift: the first 36 attempts match the original web build, up to 400 acts as the safety net.
  for (let attempt = 0; attempt < 400; attempt++) {
    const rng = mulberry32(hashString(`${key}|${attempt}`))
    const solution = morph(rng)
    const dug = dig(solution, rng, difficulty)
    if (!dug) continue
    const result: Generated = {
      puzzle: dug.puzzle,
      solution,
      difficulty,
      technique: dug.technique,
      clues: dug.clues,
      seed,
    }
    cache.set(key, result)
    return copyGenerated(result)
  }

  throw new Error(`Could not compose a ${difficulty} puzzle`)
}

function copyGenerated(puzzle: Generated): Generated {
  return {
    ...puzzle,
    puzzle: puzzle.puzzle.slice(),
    solution: puzzle.solution.slice(),
  }
}

function morph(rng: Rng): number[] {
  const map = [0, ...shuffle([1, 2, 3, 4, 5, 6, 7, 8, 9], rng)]
  const bands = shuffle([0, 1, 2], rng)
  const rowsInBand = [0, 1, 2].map(() => shuffle([0, 1, 2], rng))
  const rows: number[] = []
  for (const band of bands) {
    for (const row of rowsInBand[band] ?? []) rows.push(band * 3 + row)
  }
  const stacks = shuffle([0, 1, 2], rng)
  const colsInStack = [0, 1, 2].map(() => shuffle([0, 1, 2], rng))
  const cols: number[] = []
  for (const stack of stacks) {
    for (const col of colsInStack[stack] ?? []) cols.push(stack * 3 + col)
  }
  const transpose = rng() < 0.5
  const out = new Array<number>(81)
  for (let row = 0; row < 9; row++) {
    for (let col = 0; col < 9; col++) {
      const source = (rows[row] ?? 0) * 9 + (cols[col] ?? 0)
      const value = map[BASE[source] ?? 0] ?? 0
      const targetRow = transpose ? col : row
      const targetCol = transpose ? row : col
      out[targetRow * 9 + targetCol] = value
    }
  }
  return out
}

function removalOrder(rng: Rng): number[] {
  const pairs: number[][] = []
  for (let index = 0; index < 40; index++) pairs.push([index, 80 - index])
  pairs.push([40])
  shuffle(pairs, rng)
  return pairs.flat()
}

function dig(
  solution: readonly number[],
  rng: Rng,
  target: Difficulty,
): { puzzle: number[]; technique: Technique | null; clues: number } | null {
  const values = solution.slice()
  let saved: { puzzle: number[]; technique: Technique | null } | null = null
  let misses = 0

  for (const cell of removalOrder(rng)) {
    if ((values[cell] ?? 0) === 0) continue
    const previous = values[cell] ?? 0
    values[cell] = 0
    if (countSolutions(values, 2) !== 1) {
      values[cell] = previous
      continue
    }

    const graded = grade(values)
    if (!graded.solved || !graded.difficulty || !graded.values) {
      values[cell] = previous
      misses++
      if (misses > 28) break
      continue
    }
    if (!sameGrid(graded.values, solution)) {
      values[cell] = previous
      misses++
      continue
    }
    misses = 0
    const clues = countClues(values)
    if (graded.difficulty === target) {
      saved = { puzzle: values.slice(), technique: graded.maxTechnique }
      // Easy keeps going until a hidden single is actually required, then
      // stops so the grid stays approachable. Medium stops once pairs or
      // pointing show up. Hard stops at the first deeper technique.
      const easyReady =
        target === 'easy' &&
        ((graded.maxTechnique === 'hidden-single' && clues <= 34) || clues <= 30)
      if (easyReady || (target === 'medium' && clues <= 32) || target === 'hard') break
    } else if (saved && target === 'easy' && graded.difficulty !== 'easy') {
      break
    } else if (saved && target === 'medium' && graded.difficulty === 'hard') {
      break
    }
    if (clues <= 22) break
  }

  if (!saved) return null
  const clues = countClues(saved.puzzle)
  if (clues > MAX_CLUES[target] || clues < 22) return null
  return { puzzle: saved.puzzle, technique: saved.technique, clues }
}

function sameGrid(a: readonly number[], b: readonly number[]): boolean {
  for (let index = 0; index < 81; index++) if (a[index] !== b[index]) return false
  return true
}

export function assertBaseValid(): boolean {
  return isCompleteValid(BASE)
}
