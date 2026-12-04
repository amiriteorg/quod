/**
 * Parity fixtures for the Kotlin engine (`:engine`), written from the server's TypeScript engine
 * (`server/src/engine`), which is itself held to the iOS app's Swift engine by `server/test/engine.test.ts`.
 * The Kotlin tests in `android/engine/src/test` read these files and expect exact equality, so a daily
 * puzzle is the same grid on Android, iOS and the server.
 *
 * Regenerate (from the repository root) after any deliberate engine change, then commit the output:
 *
 *     bun run android/engine/fixtures/make-fixtures.ts
 *
 * The output is deterministic: running it twice gives the same bytes.
 */

import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { generate } from '../../../server/src/engine/generate.ts'
import { grade, proof, TECHNIQUE_RANK, type Difficulty, type Step } from '../../../server/src/engine/grader.ts'
import { hashString, mulberry32, shuffle } from '../../../server/src/engine/rng.ts'
import { dailySeed } from '../../../server/src/puzzles.ts'

const OUT = join(dirname(fileURLToPath(import.meta.url)), '..', 'src', 'test', 'resources', 'fixtures')

const DIFFICULTIES: Difficulty[] = ['easy', 'medium', 'hard']

/** First daily covered, and how many consecutive days. 2026-12-01 to 2027-02-28 crosses a year end. */
const FIRST_DAY = Date.UTC(2026, 11, 1)
const DAYS = 90

/** Practice puzzles 1...PRACTICE of every level (`practice:<level>:<n>`, the iOS PuzzleSeed). */
const PRACTICE = 10

/** One line per entry, so a diff shows exactly which puzzle moved. */
function writeLines(name: string, header: Record<string, unknown>, entries: unknown[]): void {
  const lines = entries.map((entry) => `    ${JSON.stringify(entry)}`)
  const text = `{\n  "about": ${JSON.stringify(header.about)},\n  "regenerate": ${JSON.stringify(header.regenerate)},\n  "entries": [\n${lines.join(',\n')}\n  ]\n}\n`
  writeFileSync(join(OUT, name), text)
}

/**
 * A proof step, compactly: `rank:cells` for an elimination, `rank:cells:cell=digit` for a placement.
 * `cells` are the TS step's cells joined by `.` (for X-Wing and Swordfish the TS engine lists only the
 * cells it clears; the Swift and Kotlin steps list the pattern first, then those same cells).
 */
function stepCode(step: Step): string {
  const head = `${TECHNIQUE_RANK[step.technique]}:${step.cells.join('.')}`
  return step.placement ? `${head}:${step.placement.cell}=${step.placement.digit}` : head
}

function puzzleEntry(seed: string, difficulty: Difficulty, extra: Record<string, unknown>) {
  const generated = generate(seed, difficulty)
  const graded = grade(generated.puzzle)
  const solved = proof(generated.puzzle)
  return {
    ...extra,
    seed,
    difficulty,
    puzzle: generated.puzzle.join(''),
    solution: generated.solution.join(''),
    clues: generated.clues,
    hardest: generated.technique,
    grade: {
      solved: graded.solved,
      difficulty: graded.difficulty,
      hardest: graded.maxTechnique,
      values: graded.values ? graded.values.join('') : null,
    },
    proofSolved: solved.solved,
    proof: solved.steps.map(stepCode),
  }
}

function dayKey(offset: number): string {
  return new Date(FIRST_DAY + offset * 86_400_000).toISOString().slice(0, 10)
}

function rngEntries() {
  const seeds = [
    '',
    'a',
    'foobar',
    'daily:2026-12-01',
    'daily:2026-12-01:hard',
    'sudoku-v1|medium|daily:2026-12-01|0',
    'sudoku-v1|hard|practice:hard:14|399',
    'practice:easy:1',
    // Non-ASCII, including a surrogate pair: the hash runs over UTF-16 code units.
    'Ünïcødé ✓ 🎲',
  ]
  const fromSeeds = seeds.map((seed) => {
    const hash = hashString(seed)
    const rng = mulberry32(hash)
    const values: number[] = []
    for (let i = 0; i < 64; i++) values.push(rng())
    // A fresh stream for the shuffles, as the generator uses one: 0...9 then 0...2 twice.
    const shuffler = mulberry32(hash)
    const shuffles = [
      shuffle([0, 1, 2, 3, 4, 5, 6, 7, 8, 9], shuffler),
      shuffle([0, 1, 2], shuffler),
      shuffle([0, 1, 2], shuffler),
    ]
    return { seed, hash, values, raw: values.map((v) => v * 4294967296), shuffles }
  })
  const fromStates = [0, 1, 0x6d2b79f5, 0x7fffffff, 0x80000000, 0xffffffff].map((state) => {
    const rng = mulberry32(state)
    const values: number[] = []
    for (let i = 0; i < 16; i++) values.push(rng())
    return { state, values, raw: values.map((v) => v * 4294967296) }
  })
  return { fromSeeds, fromStates }
}

mkdirSync(OUT, { recursive: true })

const regenerate = 'bun run android/engine/fixtures/make-fixtures.ts (from the repository root)'

const rng = rngEntries()
writeLines(
  'rng-seeds.json',
  { about: 'FNV-1a hashes, the first 64 mulberry32 values (and value * 2^32) and three shuffles per seed, from server/src/engine/rng.ts', regenerate },
  rng.fromSeeds,
)
writeLines(
  'rng-states.json',
  { about: 'The first 16 mulberry32 values (and value * 2^32) from raw 32-bit states, from server/src/engine/rng.ts', regenerate },
  rng.fromStates,
)

const dailies = []
for (let offset = 0; offset < DAYS; offset++) {
  const date = dayKey(offset)
  for (const difficulty of DIFFICULTIES) {
    dailies.push(puzzleEntry(dailySeed(date, difficulty), difficulty, { date }))
  }
}
writeLines(
  'dailies.json',
  {
    about: `Every daily from ${dayKey(0)} for ${DAYS} days at every level: generate() and grade() from server/src/engine, the seed from dailySeed() in server/src/puzzles.ts, and the human proof as rank:cells[:cell=digit] per step`,
    regenerate,
  },
  dailies,
)

const practice = []
for (const difficulty of DIFFICULTIES) {
  for (let n = 1; n <= PRACTICE; n++) {
    practice.push(puzzleEntry(`practice:${difficulty}:${n}`, difficulty, { number: n }))
  }
}
writeLines(
  'practice.json',
  { about: `Practice puzzles 1 to ${PRACTICE} at every level, in the same shape as dailies.json`, regenerate },
  practice,
)

console.log(`Wrote ${dailies.length} dailies, ${practice.length} practice puzzles and ${rng.fromSeeds.length + rng.fromStates.length} random streams to ${OUT}`)
