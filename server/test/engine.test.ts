import { describe, expect, test } from 'bun:test'
import { isCompleteValid } from '../src/engine/bits.ts'
import { assertBaseValid, generate } from '../src/engine/generate.ts'
import { grade, proof, type Difficulty } from '../src/engine/grader.ts'
import { hashString } from '../src/engine/rng.ts'
import { countSolutions } from '../src/engine/solver.ts'
import { dailyPuzzle, dailySeed, minimumBestSeconds, minimumSeconds, solves } from '../src/puzzles.ts'

/** The app's own fixtures (Packages/QuodKit/Tests/SudokuEngineTests/EngineTests.swift). */
const FIXTURES: { seed: string; difficulty: Difficulty; puzzle: string; solution: string }[] = [
  {
    seed: 'daily:2026-12-01',
    difficulty: 'medium',
    puzzle: '548000003000000005000000690000300956000102000483000002032000000900000000700200549',
    solution: '548961273169723485327845691271384956695172834483596712832459167954617328716238549',
  },
  {
    seed: 'suite-hard-0',
    difficulty: 'hard',
    puzzle: '000800904000040020005207083000305200900000001004018000030904600060050000200000010',
    solution: '672831954318549726495267183186395247953472861724618539531924678867153492249786315',
  },
  {
    seed: 'daily:2026-12-02',
    difficulty: 'medium',
    puzzle: '000003008000007010070100630920300070000019000060008021058001040092600000300870000',
    solution: '219463758634587219875192634921346875587219463463758921758921346192634587346875192',
  },
  {
    seed: 'suite-easy-0',
    difficulty: 'easy',
    puzzle: '000490300201007000040001500850040000069102750010050064008900010000800406000013000',
    solution: '785496321231587649946321587857649132469132758312758964578964213123875496694213875',
  },
  {
    seed: 'suite-medium-1',
    difficulty: 'medium',
    puzzle: '800000520000070019601400000010200480000700000078003050000000200150040030084000005',
    solution: '837916524542378619691425873316259487925784361478163952763591248159842736284637195',
  },
]

describe('engine parity with the iOS app', () => {
  test('the random stream matches the published FNV-1a vector', () => {
    expect(hashString('a')).toBe(0xe40c292c)
  })

  test('the base grid is valid', () => {
    expect(assertBaseValid()).toBe(true)
  })

  for (const fixture of FIXTURES) {
    test(`generate('${fixture.seed}', '${fixture.difficulty}') matches the app`, () => {
      const generated = generate(fixture.seed, fixture.difficulty)
      expect(generated.puzzle.join('')).toBe(fixture.puzzle)
      expect(generated.solution.join('')).toBe(fixture.solution)
      expect(isCompleteValid(generated.solution)).toBe(true)
      expect(countSolutions(generated.puzzle, 2)).toBe(1)
    })
  }
})

describe('daily puzzles', () => {
  test('seeds follow the app: medium is bare, easy and hard are suffixed', () => {
    expect(dailySeed('2026-12-02', 'medium')).toBe('daily:2026-12-02')
    expect(dailySeed('2026-12-02', 'easy')).toBe('daily:2026-12-02:easy')
    expect(dailySeed('2026-12-02', 'hard')).toBe('daily:2026-12-02:hard')
  })

  test('the medium daily is the fixture puzzle', () => {
    const daily = dailyPuzzle('2026-12-01', 'medium')
    expect(daily.puzzle).toBe(FIXTURES[0]?.puzzle ?? '')
    expect(daily.solution).toBe(FIXTURES[0]?.solution ?? '')
  })

  test('easy and hard dailies come from their own seeds', () => {
    for (const difficulty of ['easy', 'hard'] as const) {
      const daily = dailyPuzzle('2026-12-02', difficulty)
      expect(daily.solution).toBe(generate(`daily:2026-12-02:${difficulty}`, difficulty).solution.join(''))
      expect(daily.puzzle).not.toBe(dailyPuzzle('2026-12-02', 'medium').puzzle)
    }
  })

  test('solves() accepts only the solution', () => {
    const daily = dailyPuzzle('2026-12-01', 'medium')
    expect(solves(daily.solution, daily)).toBe(true)
    expect(solves(daily.puzzle, daily)).toBe(false)
    expect(solves(`${daily.solution}0`, daily)).toBe(false)
    const swapped = daily.solution.split('')
    const firstOpen = daily.puzzle.indexOf('0')
    swapped[firstOpen] = swapped[firstOpen] === '1' ? '2' : '1'
    expect(solves(swapped.join(''), daily)).toBe(false)
  })
})

describe('proof', () => {
  test.each(FIXTURES)('replays $seed to its solution, step by step', ({ puzzle, solution }) => {
    const givens = [...puzzle].map(Number)
    const { steps, solved } = proof(givens)
    expect(solved).toBe(true)
    const board = givens.slice()
    for (const step of steps) {
      expect(step.text.length).toBeGreaterThan(0)
      if (step.placement) board[step.placement.cell] = step.placement.digit
    }
    expect(board.join('')).toBe(solution)
    // The same placements, in the same order, as the grader that sets the difficulty.
    const placements = steps.flatMap((s) => (s.placement ? [s.placement] : []))
    expect(placements).toEqual(grade(givens).placements.map(({ cell, digit }) => ({ cell, digit })))
  })

  test('medium and hard proofs include eliminations, not only placements', () => {
    const hard = FIXTURES.find((f) => f.difficulty === 'hard')!
    const { steps } = proof([...hard.puzzle].map(Number))
    expect(steps.some((s) => s.placement === null)).toBe(true)
  })

  test('an invalid board has no proof', () => {
    expect(proof(Array(81).fill(0).map((_, i) => (i < 2 ? 5 : 0)))).toEqual({ steps: [], solved: false })
  })
})

describe('time floor parity', () => {
  test('no generated puzzle has fewer blanks than the floor assumes for its difficulty', () => {
    for (let day = 0; day < 40; day++) {
      const date = new Date(Date.UTC(2026, 0, 1) + day * 86_400_000).toISOString().slice(0, 10)
      for (const difficulty of ['easy', 'medium', 'hard'] as const) {
        const { puzzle } = dailyPuzzle(date, difficulty)
        expect(minimumSeconds(puzzle)).toBeGreaterThanOrEqual(minimumBestSeconds(difficulty))
      }
    }
    expect([minimumBestSeconds('easy'), minimumBestSeconds('medium'), minimumBestSeconds('hard')]).toEqual([16, 22, 25])
  })
})
