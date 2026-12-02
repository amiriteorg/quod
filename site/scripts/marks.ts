/**
 * Prints the site's two marks as inline SVG, from the same grids the app draws
 * (Packages/QuodKit/Sources/QuodCore/Brand.swift):
 *
 * - the voxel Q: the app icon's Q, every cell a cube seen straight on. Each cube sits in its own
 *   <g> in two layers (receding faces, then fronts), so CSS can drop them in one by one;
 * - the wordmark: pixel "Quod" in currentColor, with the Q's tail as three tangerine cubes.
 *
 *   bun scripts/marks.ts q | wordmark | qed
 *
 * Colours come from CSS custom properties (--cube-*, --tail-*), so light and dark can differ.
 */

const CELL = 10
const DEPTH = 3.15 // 0.42 × 0.75 of a cell, as in scripts/make-icon.swift

const Q = ['.###.', '#...#', '#...#', '#.*.#', '#..*.', '.##.*']
const WORD = [Q, ['....', '....', '#..#', '#..#', '#..#', '.###'], ['....', '....', '.##.', '#..#', '#..#', '.##.'], ['...#', '...#', '.###', '#..#', '#..#', '.###']]

const n = (v: number) => Number(v.toFixed(2)).toString()

type Cube = { r: number; c: number; tail: boolean; top: boolean; right: boolean }

function cubes(grid: string[], solid: (ch: string) => boolean): Cube[] {
  const at = (r: number, c: number) => grid[r]?.[c] ?? '.'
  const out: Cube[] = []
  grid.forEach((row, r) =>
    [...row].forEach((ch, c) => {
      if (!solid(ch)) return
      out.push({ r, c, tail: ch === '*', top: !solid(at(r - 1, c)), right: !solid(at(r, c + 1)) })
    }),
  )
  return out
}

const top = (x: number, y: number) => `M${n(x)} ${n(y)}h${CELL}l${DEPTH} -${DEPTH}h-${CELL}z`
const right = (x: number, y: number) => `M${n(x + CELL)} ${n(y)}l${DEPTH} -${DEPTH}v${CELL}l-${DEPTH} ${DEPTH}z`
const front = (x: number, y: number) => `M${n(x)} ${n(y)}h${CELL}v${CELL}h-${CELL}z`

/** The Quod mark: flat pixel Q body with 3D voxel cubes for its colored diagonal tail. */
function voxelQ(): string {
  const all = cubes(Q, (ch) => ch !== '.')
  // Body: bottom row up. Tail: from the bowl outward, like a pen stroke.
  all.sort((a, b) => Number(a.tail) - Number(b.tail) || (a.tail ? a.r - b.r : b.r - a.r) || a.c - b.c)
  const w = Q[0]!.length * CELL + DEPTH
  const h = Q.length * CELL
  const tailAt = (r: number, c: number) => Q[r]?.[c] === '*'
  const faces = all
    .map(({ r, c, tail }) => {
      if (!tail) return '<g></g>'
      const x = c * CELL
      const y = r * CELL
      const t = !tailAt(r - 1, c)
      const rt = !tailAt(r, c + 1)
      return `<g>${t ? `<path class="tail-t" d="${top(x, y)}"/>` : ''}${rt ? `<path class="tail-r" d="${right(x, y)}"/>` : ''}</g>`
    })
    .join('')
  const fronts = all
    .map(({ r, c, tail }) => `<g><path class="${tail ? 'tail' : 'cube'}-f" d="${front(c * CELL, r * CELL)}"/></g>`)
    .join('')
  return `<svg class="vq" viewBox="0 0 ${n(w)} ${n(h)}" role="img" aria-label="The Quod mark: a flat pixel Q with a 3D tangerine tail"><g class="faces">${faces}</g><g class="fronts">${fronts}</g></svg>`
}

/** The wordmark. Ink is one path in currentColor; the tail cubes recede behind it. */
function wordmark(): string {
  const rows = Q.map((_, r) => WORD.map((letter) => letter[r]).join('.'))
  const ink: string[] = []
  const t: string[] = []
  const rt: string[] = []
  const f: string[] = []
  for (const cube of cubes(rows, (ch) => ch !== '.')) {
    const x = cube.c * CELL
    const y = cube.r * CELL
    if (!cube.tail) {
      ink.push(front(x, y))
      continue
    }
    const tailAt = (r: number, c: number) => rows[r]?.[c] === '*'
    if (!tailAt(cube.r - 1, cube.c)) t.push(top(x, y))
    if (!tailAt(cube.r, cube.c + 1)) rt.push(right(x, y))
    f.push(front(x, y))
  }
  const w = rows[0]!.length * CELL
  return `<svg viewBox="0 0 ${w} ${Q.length * CELL}" aria-hidden="true" focusable="false"><path class="tail-t" d="${t.join('')}"/><path class="tail-r" d="${rt.join('')}"/><path fill="currentColor" d="${ink.join('')}"/><path class="tail-f" d="${f.join('')}"/></svg>`
}

/** One tangerine cube: the end-of-proof square, built rather than printed. */
function qed(): string {
  const y = DEPTH
  return `<svg class="qed" viewBox="0 0 ${n(CELL + DEPTH)} ${n(CELL + DEPTH)}" aria-hidden="true" focusable="false"><path class="tail-t" d="${top(0, y)}"/><path class="tail-r" d="${right(0, y)}"/><path class="tail-f" d="${front(0, y)}"/></svg>`
}

const which = process.argv[2]
const out = which === 'q' ? voxelQ() : which === 'wordmark' ? wordmark() : which === 'qed' ? qed() : null
if (!out) {
  console.error('usage: bun scripts/marks.ts q | wordmark | qed')
  process.exit(1)
}
console.log(out)
