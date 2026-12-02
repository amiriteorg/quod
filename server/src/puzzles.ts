/** The daily puzzles, regenerated with the app's seeded engine and kept in a small LRU. */

import { generate } from './engine/generate.ts'
import type { Difficulty } from './engine/grader.ts'

/**
 * Earliest date the server will regenerate. Bounds the work (and the engine's own memo) an
 * attacker can cause by submitting scores for arbitrary past dates.
 */
export const FIRST_DAILY = '2026-01-01'

const CAPACITY = 300

export type Daily = { puzzle: string; solution: string }

const cache = new Map<string, Daily>()

/** Must match the app: medium is `daily:DATE`, the others add `:easy` / `:hard`. */
export function dailySeed(date: string, difficulty: Difficulty): string {
  return difficulty === 'medium' ? `daily:${date}` : `daily:${date}:${difficulty}`
}

export function dailyPuzzle(date: string, difficulty: Difficulty): Daily {
  const seed = dailySeed(date, difficulty)
  const hit = cache.get(seed)
  if (hit) {
    cache.delete(seed)
    cache.set(seed, hit)
    return hit
  }
  const generated = generate(seed, difficulty)
  const daily = { puzzle: generated.puzzle.join(''), solution: generated.solution.join('') }
  cache.set(seed, daily)
  if (cache.size > CAPACITY) {
    const oldest = cache.keys().next().value
    if (oldest !== undefined) cache.delete(oldest)
  }
  return daily
}

/**
 * True when `grid` is 81 digits that keep every given and equal the puzzle's solution. The
 * generator only emits puzzles with exactly one solution, so equality is the uniqueness check.
 */
export function solves(grid: string, daily: Daily): boolean {
  if (!/^[1-9]{81}$/.test(grid)) return false
  for (let index = 0; index < 81; index++) {
    const given = daily.puzzle[index]
    if (given !== '0' && given !== grid[index]) return false
  }
  return grid === daily.solution
}
