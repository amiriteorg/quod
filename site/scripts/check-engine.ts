/**
 * The site composes today's medium daily in the browser, so its copy of the engine must give the
 * app's grids exactly. Run with `bun scripts/check-engine.ts` from site/.
 *
 * 1. The copy in src/engine/ is byte-identical to ../server/src/engine/ (when that folder exists).
 * 2. A pinned daily matches the grid the app and the server produce.
 */
import { existsSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { generate } from '../src/engine/generate.ts'

const here = join(import.meta.dir, '..')
const files = ['bits.ts', 'rng.ts', 'solver.ts', 'grader.ts', 'generate.ts']
let failed = false

const server = join(here, '..', 'server', 'src', 'engine')
if (existsSync(server)) {
  for (const file of files) {
    const same = readFileSync(join(here, 'src', 'engine', file)).equals(readFileSync(join(server, file)))
    console.log(`${same ? 'same' : 'DIFFERS'}  src/engine/${file}`)
    if (!same) failed = true
  }
} else {
  console.log('skipped: ../server/src/engine not found, copy not compared')
}

const pinned: [string, string][] = [
  ['daily:2026-12-01', '548000003000000005000000690000300956000102000483000002032000000900000000700200549'],
]
for (const [seed, expected] of pinned) {
  const started = performance.now()
  const got = generate(seed, 'medium').puzzle.join('')
  const ms = (performance.now() - started).toFixed(1)
  const ok = got === expected
  console.log(`${ok ? 'ok' : 'MISMATCH'}  ${seed} medium in ${ms} ms`)
  if (!ok) {
    console.log(`  expected ${expected}\n  got      ${got}`)
    failed = true
  }
}

const date = process.argv[2]
if (date) {
  const today = generate(`daily:${date}`, 'medium')
  console.log(`daily:${date} medium`)
  console.log(`  puzzle   ${today.puzzle.join('')}`)
  console.log(`  solution ${today.solution.join('')}`)
  console.log(`  hardest  ${today.technique}, ${today.clues} clues`)
}

if (failed) process.exit(1)
