/**
 * Today's daily, proving itself. The grid is composed in the browser by the server's own engine
 * (imported from ../../server/src/engine, not copied), from the visitor's local date, so it is the
 * grid the app shows today. `proof()` gives every human step, and this replays them one by one.
 */
import { generate } from '../../server/src/engine/generate.ts'
import { proof, TECHNIQUE_RANK, techniqueLabel, type Difficulty, type Step } from '../../server/src/engine/grader.ts'

const LEVELS: readonly Difficulty[] = ['easy', 'medium', 'hard']
const NAMES: Record<Difficulty, string> = { easy: 'Easy', medium: 'Medium', hard: 'Hard' }
/** Placements are quick; eliminations hold long enough to read. */
const PACE = { placement: 560, elimination: 1700, start: 900 }

export const LEVEL_EVENT = 'quod:level'

type Daily = { givens: number[]; steps: Step[]; hardest: string }

/** The app's seeds: medium is `daily:DATE`, the others add `:easy` / `:hard`. */
function seed(date: string, level: Difficulty): string {
  return level === 'medium' ? `daily:${date}` : `daily:${date}:${level}`
}

export function localDate(now = new Date()): string {
  const y = now.getFullYear()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

const cache = new Map<string, Daily>()

function daily(date: string, level: Difficulty): Daily {
  const key = `${date}|${level}`
  const hit = cache.get(key)
  if (hit) return hit
  const { puzzle } = generate(seed(date, level), level)
  const { steps } = proof(puzzle)
  const top = steps.reduce((best, s) => (TECHNIQUE_RANK[s.technique] > TECHNIQUE_RANK[best.technique] ? s : best), steps[0]!)
  const made = { givens: puzzle, steps, hardest: techniqueLabel(top.technique).toLowerCase() }
  cache.set(key, made)
  return made
}

export function startProof(): void {
  const root = document.querySelector<HTMLElement>('[data-proof]')
  const grid = root?.querySelector<HTMLElement>('[data-grid]')
  if (!root || !grid) return
  const $ = <T extends HTMLElement>(sel: string) => root.querySelector<T>(sel)
  const tech = $('[data-tech]')
  const text = $('[data-text]')
  const count = $('[data-count]')
  const bar = $('[data-bar]')
  const play = $<HTMLButtonElement>('[data-play]')
  const next = $<HTMLButtonElement>('[data-step]')
  const status = $('[data-status]')
  const levelName = document.querySelector('[data-level-name]')
  const dateLabel = document.querySelector('[data-today-date]')
  const tabs = [...document.querySelectorAll<HTMLButtonElement>('[data-level]')]
  const still = window.matchMedia('(prefers-reduced-motion: reduce)')

  const date = localDate()
  if (dateLabel) {
    dateLabel.textContent = new Date().toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' })
  }

  const cells = Array.from({ length: 81 }, () => {
    const cell = document.createElement('span')
    cell.className = 'cell'
    grid.append(cell)
    return cell
  })

  let level: Difficulty = 'easy'
  let current: Daily
  let index = 0
  let timer = 0
  let playing = false
  let visible = false
  let started = false

  function setCaption(t: string, body: string, right: string) {
    if (tech) tech.textContent = t
    if (text) text.textContent = body
    if (count) count.textContent = right
  }

  function reset() {
    stop()
    current = daily(date, level)
    index = 0
    root!.classList.remove('is-done')
    current.givens.forEach((v, i) => {
      const cell = cells[i]!
      cell.textContent = v ? String(v) : ''
      cell.className = v ? 'cell is-given' : 'cell'
    })
    grid.setAttribute('aria-label', `Today’s ${NAMES[level]} Sudoku grid`)
    if (levelName) levelName.textContent = NAMES[level]
    setCaption(`${current.steps.length} steps.`, `The hardest is a ${current.hardest}.`, still.matches ? 'Press Play to step through' : '')
    if (bar) bar.style.transform = 'scaleX(0)'
    syncButtons()
  }

  function show(step: Step) {
    for (const cell of cells) cell.classList.remove('is-focus', 'is-hit')
    for (const i of step.cells) cells[i]?.classList.add('is-focus')
    if (step.placement) {
      const cell = cells[step.placement.cell]!
      cell.textContent = String(step.placement.digit)
      cell.classList.add('is-pen', 'is-hit')
    }
    setCaption(`${techniqueLabel(step.technique)}.`, step.text, `Step ${index} of ${current.steps.length}`)
    if (bar) bar.style.transform = `scaleX(${index / current.steps.length})`
  }

  function finish() {
    stop()
    for (const cell of cells) cell.classList.remove('is-focus', 'is-hit')
    root!.classList.add('is-done')
    setCaption('Q.E.D.', `Solved in ${current.steps.length} steps. The hardest was a ${current.hardest}.`, '')
    if (status) status.textContent = `Solved. ${current.steps.length} steps; the hardest was a ${current.hardest}.`
    syncButtons()
  }

  function advance() {
    const step = current.steps[index]
    if (!step) return finish()
    index += 1
    show(step)
    if (index >= current.steps.length) {
      timer = window.setTimeout(finish, PACE.elimination)
      return
    }
    if (playing) timer = window.setTimeout(advance, step.placement ? PACE.placement : PACE.elimination)
  }

  function start(delay = PACE.start) {
    if (root!.classList.contains('is-done')) reset()
    playing = true
    started = true
    window.clearTimeout(timer)
    timer = window.setTimeout(advance, delay)
    syncButtons()
  }

  function stop() {
    playing = false
    window.clearTimeout(timer)
    syncButtons()
  }

  function syncButtons() {
    const done = root!.classList.contains('is-done')
    if (play) {
      play.textContent = done ? 'Replay' : playing ? 'Pause' : 'Play'
      play.setAttribute('aria-pressed', String(playing))
    }
    if (next) next.disabled = done
  }

  play?.addEventListener('click', () => (playing ? stop() : start(150)))
  next?.addEventListener('click', () => {
    stop()
    advance()
  })

  for (const tab of tabs) {
    tab.addEventListener('click', () => {
      const chosen = tab.dataset.level as Difficulty
      if (!LEVELS.includes(chosen) || chosen === level) return
      level = chosen
      for (const t of tabs) t.setAttribute('aria-pressed', String(t === tab))
      reset()
      document.dispatchEvent(new CustomEvent(LEVEL_EVENT, { detail: { level, date } }))
      if (visible && !still.matches) start()
    })
  }

  // Play while on screen; stop when it scrolls away or the tab is hidden. Reduced motion: never on its own.
  new IntersectionObserver(
    ([entry]) => {
      visible = Boolean(entry?.isIntersecting)
      if (!visible) return stop()
      if (!still.matches && !started) start()
    },
    { threshold: 0.35 },
  ).observe(grid)
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) stop()
  })

  reset()
  document.dispatchEvent(new CustomEvent(LEVEL_EVENT, { detail: { level, date } }))
}
