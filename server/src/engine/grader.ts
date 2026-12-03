import {
  ALL,
  BOXES,
  COLS,
  ROWS,
  UNITS,
  bitCount,
  bitIndex,
  boxIndex,
  colOf,
  combinations,
  countClues,
  digitBit,
  maskDigits,
  rowOf,
  sees,
  unitName,
} from './bits.ts'

export const TECHNIQUE_RANK = {
  'naked-single': 1,
  'hidden-single': 2,
  'naked-pair': 3,
  'hidden-pair': 4,
  pointing: 5,
  claiming: 6,
  'naked-triple': 7,
  'hidden-triple': 8,
  'x-wing': 9,
  'y-wing': 10,
  swordfish: 11,
} as const

export type Technique = keyof typeof TECHNIQUE_RANK

export type Difficulty = 'easy' | 'medium' | 'hard'

export type Step = {
  technique: Technique
  text: string
  cells: number[]
  placement: { cell: number; digit: number } | null
}

export type Grade = {
  solved: boolean
  difficulty: Difficulty | null
  maxTechnique: Technique | null
  placements: { cell: number; digit: number; technique: Technique }[]
  values: number[] | null
}

const ORDER: readonly Technique[] = [
  'naked-single',
  'hidden-single',
  'naked-pair',
  'hidden-pair',
  'pointing',
  'claiming',
  'naked-triple',
  'hidden-triple',
  'x-wing',
  'y-wing',
  'swordfish',
]

type ApplyResult = Step | 'contradiction' | null

export function difficultyOfRank(rank: number): Difficulty {
  if (rank <= TECHNIQUE_RANK['hidden-single']) return 'easy'
  if (rank <= TECHNIQUE_RANK.claiming) return 'medium'
  return 'hard'
}

export function techniqueLabel(technique: Technique): string {
  switch (technique) {
    case 'naked-single':
      return 'Naked single'
    case 'hidden-single':
      return 'Hidden single'
    case 'naked-pair':
      return 'Naked pair'
    case 'hidden-pair':
      return 'Hidden pair'
    case 'pointing':
      return 'Pointing'
    case 'claiming':
      return 'Box claim'
    case 'naked-triple':
      return 'Naked triple'
    case 'hidden-triple':
      return 'Hidden triple'
    case 'x-wing':
      return 'X-Wing'
    case 'y-wing':
      return 'Y-Wing'
    case 'swordfish':
      return 'Swordfish'
  }
}

function joinDigits(digits: number[]): string {
  if (digits.length === 1) return String(digits[0])
  if (digits.length === 2) return `${digits[0]} and ${digits[1]}`
  return `${digits.slice(0, -1).join(', ')}, and ${digits[digits.length - 1]}`
}

function place(values: number[], cand: Uint16Array, cell: number, digit: number): boolean {
  const bit = digitBit(digit)
  if (values[cell] !== 0) return false
  if ((cand[cell] & bit) === 0) return false
  values[cell] = digit
  cand[cell] = 0
  for (let other = 0; other < 81; other++) {
    if (other === cell || values[other] !== 0) continue
    if (!sees(cell, other)) continue
    if (cand[other] & bit) {
      cand[other] ^= bit
      if (cand[other] === 0) return false
    }
  }
  return true
}

function eliminate(
  cells: readonly number[],
  bit: number,
  values: number[],
  cand: Uint16Array,
  skip: (index: number) => boolean,
): number[] | 'contradiction' {
  const removed: number[] = []
  for (const index of cells) {
    if (skip(index) || values[index] !== 0) continue
    if (cand[index] & bit) {
      cand[index] ^= bit
      if (cand[index] === 0) return 'contradiction'
      removed.push(index)
    }
  }
  return removed
}

function nakedSingle(values: number[], cand: Uint16Array): ApplyResult {
  for (let index = 0; index < 81; index++) {
    if (values[index] !== 0 || bitCount(cand[index] ?? 0) !== 1) continue
    const digit = bitIndex(cand[index] ?? 0) + 1
    if (!place(values, cand, index, digit)) return 'contradiction'
    return {
      technique: 'naked-single',
      text: `Only ${digit} can go in row ${rowOf(index) + 1}, column ${colOf(index) + 1}.`,
      cells: [index],
      placement: { cell: index, digit },
    }
  }
  return null
}

function hiddenSingle(values: number[], cand: Uint16Array): ApplyResult {
  for (const unit of UNITS) {
    for (let digitIndex = 0; digitIndex < 9; digitIndex++) {
      const bit = 1 << digitIndex
      let found = -1
      let count = 0
      for (const index of unit) {
        if (values[index] === 0 && (cand[index] & bit)) {
          count++
          found = index
          if (count > 1) break
        }
      }
      if (count !== 1 || found < 0 || bitCount(cand[found] ?? 0) <= 1) continue
      const digit = digitIndex + 1
      if (!place(values, cand, found, digit)) return 'contradiction'
      return {
        technique: 'hidden-single',
        text: `${digit} fits in only one cell of ${unitName(unit)}.`,
        cells: [found],
        placement: { cell: found, digit },
      }
    }
  }
  return null
}

function nakedSet(values: number[], cand: Uint16Array, size: 2 | 3): ApplyResult {
  const technique: Technique = size === 2 ? 'naked-pair' : 'naked-triple'
  for (const unit of UNITS) {
    const open = unit.filter((index) => {
      if (values[index] !== 0) return false
      const count = bitCount(cand[index] ?? 0)
      return count >= 2 && count <= size
    })
    if (open.length < size) continue
    for (const group of combinations(open, size)) {
      let union = 0
      for (const index of group) union |= cand[index] ?? 0
      if (bitCount(union) !== size) continue
      const removed: number[] = []
      let broken = false
      for (const index of unit) {
        if (group.includes(index) || values[index] !== 0) continue
        if (cand[index] & union) {
          cand[index] &= ~union
          if (cand[index] === 0) broken = true
          removed.push(index)
        }
      }
      if (broken) return 'contradiction'
      if (removed.length === 0) continue
      const digits = joinDigits(maskDigits(union))
      const where = unitName(unit)
      return {
        technique,
        text:
          size === 2
            ? `A pair in ${where} locks ${digits} into two cells.`
            : `A triple in ${where} locks ${digits} into three cells.`,
        cells: [...group, ...removed],
        placement: null,
      }
    }
  }
  return null
}

function hiddenSet(values: number[], cand: Uint16Array, size: 2 | 3): ApplyResult {
  const technique: Technique = size === 2 ? 'hidden-pair' : 'hidden-triple'
  for (const unit of UNITS) {
    const positions: number[][] = Array.from({ length: 9 }, () => [])
    for (const index of unit) {
      if (values[index] !== 0) continue
      let mask = cand[index] ?? 0
      while (mask) {
        const bit = mask & -mask
        positions[bitIndex(bit)]?.push(index)
        mask ^= bit
      }
    }
    const digits = positions
      .map((cells, digitIndex) => ({ digitIndex, cells }))
      .filter((entry) => entry.cells.length >= 2 && entry.cells.length <= size)
    if (digits.length < size) continue
    for (const group of combinations(digits, size)) {
      const covered = new Set<number>()
      for (const entry of group) for (const index of entry.cells) covered.add(index)
      if (covered.size !== size) continue
      let keep = 0
      for (const entry of group) keep |= 1 << entry.digitIndex
      const removed: number[] = []
      let broken = false
      for (const index of covered) {
        const extra = (cand[index] ?? 0) & ~keep
        if (!extra) continue
        cand[index] = (cand[index] ?? 0) & keep
        if (cand[index] === 0) broken = true
        removed.push(index)
      }
      if (broken) return 'contradiction'
      if (removed.length === 0) continue
      const names = joinDigits(group.map((entry) => entry.digitIndex + 1))
      return {
        technique,
        text:
          size === 2
            ? `In ${unitName(unit)}, ${names} share a hidden pair.`
            : `In ${unitName(unit)}, ${names} share a hidden triple.`,
        cells: [...covered, ...removed],
        placement: null,
      }
    }
  }
  return null
}

function pointing(values: number[], cand: Uint16Array): ApplyResult {
  for (let box = 0; box < 9; box++) {
    const cells = BOXES[box] ?? []
    for (let digitIndex = 0; digitIndex < 9; digitIndex++) {
      const bit = 1 << digitIndex
      const hits = cells.filter((index) => values[index] === 0 && (cand[index] & bit))
      if (hits.length < 2) continue
      const row = rowOf(hits[0] ?? 0)
      const col = colOf(hits[0] ?? 0)
      if (hits.every((index) => rowOf(index) === row)) {
        const removed = eliminate(ROWS[row] ?? [], bit, values, cand, (index) => boxIndex(index) === box)
        if (removed === 'contradiction') return 'contradiction'
        if (removed.length > 0) {
          return {
            technique: 'pointing',
            text: `In box ${box + 1}, ${digitIndex + 1} points along row ${row + 1}.`,
            cells: [...hits, ...removed],
            placement: null,
          }
        }
      }
      if (hits.every((index) => colOf(index) === col)) {
        const removed = eliminate(COLS[col] ?? [], bit, values, cand, (index) => boxIndex(index) === box)
        if (removed === 'contradiction') return 'contradiction'
        if (removed.length > 0) {
          return {
            technique: 'pointing',
            text: `In box ${box + 1}, ${digitIndex + 1} points along column ${col + 1}.`,
            cells: [...hits, ...removed],
            placement: null,
          }
        }
      }
    }
  }
  return null
}

function claiming(values: number[], cand: Uint16Array): ApplyResult {
  const lines: { cells: readonly number[]; same: (index: number) => boolean; label: (index: number) => string }[] = []
  for (let row = 0; row < 9; row++) {
    lines.push({
      cells: ROWS[row] ?? [],
      same: (index) => rowOf(index) === row,
      label: () => `row ${row + 1}`,
    })
  }
  for (let col = 0; col < 9; col++) {
    lines.push({
      cells: COLS[col] ?? [],
      same: (index) => colOf(index) === col,
      label: () => `column ${col + 1}`,
    })
  }
  for (const line of lines) {
    for (let digitIndex = 0; digitIndex < 9; digitIndex++) {
      const bit = 1 << digitIndex
      const hits = line.cells.filter((index) => values[index] === 0 && (cand[index] & bit))
      if (hits.length < 2) continue
      const box = boxIndex(hits[0] ?? 0)
      if (!hits.every((index) => boxIndex(index) === box)) continue
      const removed = eliminate(BOXES[box] ?? [], bit, values, cand, (index) => line.same(index))
      if (removed === 'contradiction') return 'contradiction'
      if (removed.length === 0) continue
      return {
        technique: 'claiming',
        text: `In ${line.label(hits[0] ?? 0)}, ${digitIndex + 1} is claimed by box ${box + 1}.`,
        cells: [...hits, ...removed],
        placement: null,
      }
    }
  }
  return null
}

function fish(values: number[], cand: Uint16Array, size: 2 | 3): ApplyResult {
  const technique: Technique = size === 2 ? 'x-wing' : 'swordfish'
  for (let digitIndex = 0; digitIndex < 9; digitIndex++) {
    const bit = 1 << digitIndex
    const digit = digitIndex + 1
    const rowCols: number[][] = []
    for (let row = 0; row < 9; row++) {
      const cols: number[] = []
      for (let col = 0; col < 9; col++) {
        const index = row * 9 + col
        if (values[index] === 0 && (cand[index] & bit)) cols.push(col)
      }
      rowCols.push(cols)
    }
    const rowCandidates = rowCols
      .map((cols, row) => ({ line: row, spots: cols }))
      .filter((entry) => entry.spots.length >= 2 && entry.spots.length <= size)
    const rowHit = fishLines(rowCandidates, size, (lines, cover) => {
      const removed: number[] = []
      for (let row = 0; row < 9; row++) {
        if (lines.has(row)) continue
        for (const col of cover) {
          const index = row * 9 + col
          if (values[index] === 0 && (cand[index] & bit)) {
            cand[index] ^= bit
            if (cand[index] === 0) return 'contradiction'
            removed.push(index)
          }
        }
      }
      return removed
    })
    if (rowHit === 'contradiction') return 'contradiction'
    if (rowHit && rowHit.length > 0) {
      return {
        technique,
        text:
          size === 2
            ? `${digit} forms an X-Wing on two rows, locking those columns.`
            : `${digit} forms a swordfish on three rows.`,
        cells: rowHit,
        placement: null,
      }
    }

    const colRows: number[][] = []
    for (let col = 0; col < 9; col++) {
      const rows: number[] = []
      for (let row = 0; row < 9; row++) {
        const index = row * 9 + col
        if (values[index] === 0 && (cand[index] & bit)) rows.push(row)
      }
      colRows.push(rows)
    }
    const colCandidates = colRows
      .map((rows, col) => ({ line: col, spots: rows }))
      .filter((entry) => entry.spots.length >= 2 && entry.spots.length <= size)
    const colHit = fishLines(colCandidates, size, (lines, cover) => {
      const removed: number[] = []
      for (let col = 0; col < 9; col++) {
        if (lines.has(col)) continue
        for (const row of cover) {
          const index = row * 9 + col
          if (values[index] === 0 && (cand[index] & bit)) {
            cand[index] ^= bit
            if (cand[index] === 0) return 'contradiction'
            removed.push(index)
          }
        }
      }
      return removed
    })
    if (colHit === 'contradiction') return 'contradiction'
    if (colHit && colHit.length > 0) {
      return {
        technique,
        text:
          size === 2
            ? `${digit} forms an X-Wing on two columns, locking those rows.`
            : `${digit} forms a swordfish on three columns.`,
        cells: colHit,
        placement: null,
      }
    }
  }
  return null
}

function fishLines(
  lines: { line: number; spots: number[] }[],
  size: number,
  apply: (chosen: Set<number>, cover: Set<number>) => number[] | 'contradiction',
): number[] | 'contradiction' | null {
  if (lines.length < size) return null
  for (const group of combinations(lines, size)) {
    const cover = new Set<number>()
    for (const entry of group) for (const spot of entry.spots) cover.add(spot)
    if (cover.size !== size) continue
    const chosen = new Set(group.map((entry) => entry.line))
    const removed = apply(chosen, cover)
    if (removed === 'contradiction') return 'contradiction'
    if (removed.length > 0) return removed
  }
  return null
}

function yWing(values: number[], cand: Uint16Array): ApplyResult {
  const bivalue: number[] = []
  for (let index = 0; index < 81; index++) {
    if (values[index] === 0 && bitCount(cand[index] ?? 0) === 2) bivalue.push(index)
  }
  for (const pivot of bivalue) {
    const pivotMask = cand[pivot] ?? 0
    for (const left of bivalue) {
      if (left === pivot || !sees(pivot, left)) continue
      const leftMask = cand[left] ?? 0
      const shared = leftMask & pivotMask
      if (bitCount(shared) !== 1) continue
      const wingBit = leftMask & ~pivotMask
      if (bitCount(wingBit) !== 1) continue
      const otherBit = pivotMask & ~shared
      for (const right of bivalue) {
        if (right === pivot || right === left || sees(left, right) || !sees(pivot, right)) continue
        if ((cand[right] ?? 0) !== (otherBit | wingBit)) continue
        const removed: number[] = []
        let broken = false
        for (let index = 0; index < 81; index++) {
          if (values[index] !== 0 || index === left || index === right) continue
          if ((cand[index] & wingBit) === 0 || !sees(index, left) || !sees(index, right)) continue
          cand[index] ^= wingBit
          if (cand[index] === 0) broken = true
          removed.push(index)
        }
        if (broken) return 'contradiction'
        if (removed.length === 0) continue
        const digit = bitIndex(wingBit) + 1
        return {
          technique: 'y-wing',
          text: `A Y-wing removes ${digit} from cells that see both wings.`,
          cells: [pivot, left, right, ...removed],
          placement: null,
        }
      }
    }
  }
  return null
}

function apply(technique: Technique, values: number[], cand: Uint16Array): ApplyResult {
  switch (technique) {
    case 'naked-single':
      return nakedSingle(values, cand)
    case 'hidden-single':
      return hiddenSingle(values, cand)
    case 'naked-pair':
      return nakedSet(values, cand, 2)
    case 'hidden-pair':
      return hiddenSet(values, cand, 2)
    case 'pointing':
      return pointing(values, cand)
    case 'claiming':
      return claiming(values, cand)
    case 'naked-triple':
      return nakedSet(values, cand, 3)
    case 'hidden-triple':
      return hiddenSet(values, cand, 3)
    case 'x-wing':
      return fish(values, cand, 2)
    case 'y-wing':
      return yWing(values, cand)
    case 'swordfish':
      return fish(values, cand, 3)
  }
}

function prepare(puzzle: readonly number[]): { values: number[]; cand: Uint16Array } | null {
  const values = puzzle.slice()
  const cand = new Uint16Array(81)
  const rowUsed = new Uint16Array(9)
  const colUsed = new Uint16Array(9)
  const boxUsed = new Uint16Array(9)
  for (let index = 0; index < 81; index++) {
    const value = values[index] ?? 0
    if (!value) continue
    if (value < 1 || value > 9) return null
    const bit = digitBit(value)
    const row = rowOf(index)
    const col = colOf(index)
    const box = boxIndex(index)
    if (rowUsed[row] & bit || colUsed[col] & bit || boxUsed[box] & bit) return null
    rowUsed[row] |= bit
    colUsed[col] |= bit
    boxUsed[box] |= bit
  }
  for (let index = 0; index < 81; index++) {
    if (values[index]) continue
    const mask = ALL & ~(rowUsed[rowOf(index)] | colUsed[colOf(index)] | boxUsed[boxIndex(index)])
    if (mask === 0) return null
    cand[index] = mask
  }
  return { values, cand }
}

function findStep(values: number[], cand: Uint16Array, maxRank: number): Step | null {
  for (const technique of ORDER) {
    if (TECHNIQUE_RANK[technique] > maxRank) break
    const trialValues = values.slice()
    const trialCand = cand.slice()
    const result = apply(technique, trialValues, trialCand)
    if (result === 'contradiction' || result === null) continue
    for (let index = 0; index < 81; index++) {
      values[index] = trialValues[index] ?? 0
      cand[index] = trialCand[index] ?? 0
    }
    return result
  }
  return null
}

const emptyGrade = (): Grade => ({
  solved: false,
  difficulty: null,
  maxTechnique: null,
  placements: [],
  values: null,
})

/** Solve with human techniques up to `maxRank` and report the hardest one required. */
export function grade(puzzle: readonly number[], maxRank: number = TECHNIQUE_RANK.swordfish): Grade {
  const board = prepare(puzzle)
  if (!board) return emptyGrade()
  const { values, cand } = board
  let maxTechnique: Technique | null = null
  let max = 0
  const placements: Grade['placements'] = []

  for (let guard = 0; guard < 320; guard++) {
    if (countClues(values) === 81) {
      return {
        solved: true,
        difficulty: difficultyOfRank(max),
        maxTechnique,
        placements,
        values,
      }
    }
    const step = findStep(values, cand, maxRank)
    if (!step) return { ...emptyGrade(), maxTechnique, placements }
    const rank = TECHNIQUE_RANK[step.technique]
    if (rank > max) {
      max = rank
      maxTechnique = step.technique
    }
    if (step.placement) {
      placements.push({ cell: step.placement.cell, digit: step.placement.digit, technique: step.technique })
    }
  }
  return emptyGrade()
}

/**
 * Every step of the human solve, in order: eliminations as well as placements, each with its
 * technique, explanation and cells. Candidates carry over between steps, which `nextStep` cannot
 * do. Ends early, with `solved: false`, if the known techniques get stuck. quod.app replays this.
 */
export function proof(puzzle: readonly number[]): { steps: Step[]; solved: boolean } {
  const board = prepare(puzzle)
  if (!board) return { steps: [], solved: false }
  const { values, cand } = board
  const steps: Step[] = []
  for (let guard = 0; guard < 320; guard++) {
    if (countClues(values) === 81) return { steps, solved: true }
    const step = findStep(values, cand, TECHNIQUE_RANK.swordfish)
    if (!step) break
    steps.push(step)
  }
  return { steps, solved: false }
}

/** The next logical step on a partial board, or null when the known techniques are stuck. */
export function nextStep(board: readonly number[]): Step | null {
  const prepared = prepare(board)
  if (!prepared) return null
  return findStep(prepared.values, prepared.cand, TECHNIQUE_RANK.swordfish)
}

/** Apply one named technique to a candidate grid. Used by the technique tests. */
export function applyTechniqueForTest(
  technique: Technique,
  values: number[],
  cand: number[],
): Step | null {
  const trialValues = values.slice()
  const trialCand = Uint16Array.from(cand)
  const result = apply(technique, trialValues, trialCand)
  if (!result || result === 'contradiction') return null
  for (let index = 0; index < 81; index++) {
    values[index] = trialValues[index] ?? 0
    cand[index] = trialCand[index] ?? 0
  }
  return result
}
