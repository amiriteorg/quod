/**
 * Today's medium daily, playable on the page. The grid is composed here from the visitor's local
 * date with the app's own engine (src/engine, copied verbatim), so it is the grid the app shows.
 * Progress is kept per date in localStorage, when the browser allows it.
 */
import { generate } from './engine/generate.ts'
import { startMark } from './mark.ts'

type Saved = {
  v: 1
  puzzle: string
  values: string
  elapsed: number
  mistakes: number
  solved: boolean
}

const STORE = 'quod.daily.'
const reduceMotion = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches

function dayKey(date: Date): string {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

function clock(ms: number): string {
  const total = Math.floor(ms / 1000)
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = String(total % 60).padStart(2, '0')
  return h ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`
}

function spoken(ms: number): string {
  const total = Math.floor(ms / 1000)
  const m = Math.floor(total / 60)
  const s = total % 60
  const parts: string[] = []
  if (m) parts.push(`${m} minute${m === 1 ? '' : 's'}`)
  parts.push(`${s} second${s === 1 ? '' : 's'}`)
  return parts.join(' ')
}

function mistakeLine(n: number): string {
  return n === 0 ? 'Without a mistake.' : `With ${n} mistake${n === 1 ? '' : 's'}.`
}

function read(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

function write(key: string, value: string): void {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // Private windows and blocked storage: the puzzle still works, it just forgets.
  }
}

const row = (i: number) => (i / 9) | 0
const col = (i: number) => i % 9
const box = (i: number) => ((row(i) / 3) | 0) * 3 + ((col(i) / 3) | 0)

function unitCells(kind: 'row' | 'column' | 'box', n: number): number[] {
  const out: number[] = []
  for (let i = 0; i < 81; i++) {
    if ((kind === 'row' && row(i) === n) || (kind === 'column' && col(i) === n) || (kind === 'box' && box(i) === n)) {
      out.push(i)
    }
  }
  return out
}

function start(): void {
  const root = document.querySelector<HTMLElement>('[data-play]')
  const board = root?.querySelector<HTMLElement>('[data-board]')
  if (!root || !board) return

  const today = new Date()
  const key = dayKey(today)
  const seed = `daily:${key}`
  const game = generate(seed, 'medium')
  const givens = game.puzzle
  const solution = game.solution
  const puzzleString = givens.join('')
  board.dataset.puzzle = puzzleString

  for (const el of document.querySelectorAll<HTMLElement>('[data-seed]')) el.textContent = seed
  const dateLabel = new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short' }).format(today)
  for (const el of root.querySelectorAll<HTMLElement>('[data-date]')) el.textContent = dateLabel

  const timerEl = root.querySelector<HTMLElement>('[data-timer]')
  const mistakesEl = root.querySelector<HTMLElement>('[data-mistakes]')
  const statusEl = root.querySelector<HTMLElement>('[data-status]')
  const pad = root.querySelector<HTMLElement>('[data-pad]')
  const solvedEl = root.querySelector<HTMLElement>('[data-solved]')
  const solvedTime = root.querySelector<HTMLElement>('[data-solved-time]')
  const solvedMistakes = root.querySelector<HTMLElement>('[data-solved-mistakes]')
  const restart = root.querySelector<HTMLButtonElement>('[data-restart]')
  const share = root.querySelector<HTMLButtonElement>('[data-share]')
  const sel = board.querySelector<HTMLElement>('.sel')
  const keys = new Map<number, HTMLButtonElement>()
  for (const button of root.querySelectorAll<HTMLButtonElement>('[data-digit]')) {
    keys.set(Number(button.dataset.digit), button)
  }

  // State

  let values = givens.slice()
  let elapsed = 0
  let mistakes = 0
  let solved = false
  let started = false
  let runningSince: number | null = null
  let selected = -1
  let dragging = false

  const saved = (() => {
    const raw = read(STORE + key)
    if (!raw) return null
    try {
      const data = JSON.parse(raw) as Saved
      if (data.v !== 1 || data.puzzle !== puzzleString || typeof data.values !== 'string' || data.values.length !== 81) {
        return null
      }
      const restored = data.values.split('').map(Number)
      for (let i = 0; i < 81; i++) {
        const v = restored[i] ?? 0
        if (!(v >= 0 && v <= 9) || (givens[i] && v !== givens[i])) return null
      }
      return { ...data, restored }
    } catch {
      return null
    }
  })()

  if (saved) {
    values = saved.restored
    elapsed = Math.max(0, Number(saved.elapsed) || 0)
    mistakes = Math.max(0, Number(saved.mistakes) || 0)
    solved = Boolean(saved.solved) && values.every((v, i) => v === solution[i])
    started = elapsed > 0 || values.some((v, i) => v && !givens[i])
  }

  const persist = () => {
    const data: Saved = {
      v: 1,
      puzzle: puzzleString,
      values: values.join(''),
      elapsed: now(),
      mistakes,
      solved,
    }
    write(STORE + key, JSON.stringify(data))
  }

  // Timer

  const now = () => elapsed + (runningSince === null ? 0 : performance.now() - runningSince)
  let lastShown = ''
  const showTime = () => {
    const text = clock(now())
    if (text !== lastShown && timerEl) {
      timerEl.textContent = text
      lastShown = text
    }
  }
  const engage = () => {
    started = true
    run()
  }
  const run = () => {
    if (solved || runningSince !== null || document.hidden) return
    runningSince = performance.now()
    root.dataset.state = 'playing'
  }
  const pause = () => {
    if (runningSince === null) return
    elapsed = now()
    runningSince = null
  }
  let lastSave = 0
  window.setInterval(() => {
    showTime()
    if (runningSince !== null && performance.now() - lastSave > 5000) {
      lastSave = performance.now()
      persist()
    }
  }, 250)
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      pause()
      persist()
    } else if (started && !solved) {
      run()
    }
  })
  window.addEventListener('pagehide', () => {
    pause()
    persist()
  })

  // Cells

  const cells: HTMLElement[] = []
  const digits: HTMLElement[] = []
  const fragment = document.createDocumentFragment()
  for (let r = 0; r < 9; r++) {
    const rowEl = document.createElement('div')
    rowEl.className = 'board-row'
    rowEl.setAttribute('role', 'row')
    for (let c = 0; c < 9; c++) {
      const i = r * 9 + c
      const cell = document.createElement('div')
      cell.className = 'cell'
      cell.setAttribute('role', 'gridcell')
      cell.tabIndex = -1
      cell.dataset.i = String(i)
      const digit = document.createElement('span')
      digit.className = 'd'
      digit.setAttribute('aria-hidden', 'true')
      digit.addEventListener('animationend', () => digit.classList.remove('is-new', 'is-off'))
      cell.append(digit)
      cell.addEventListener('animationend', (event) => {
        if (event.target === cell) cell.classList.remove('is-closing')
      })
      rowEl.append(cell)
      cells.push(cell)
      digits.push(digit)
    }
    fragment.append(rowEl)
  }
  board.prepend(fragment)
  cells[0]!.tabIndex = 0

  const label = (i: number) => {
    const where = `Row ${row(i) + 1}, column ${col(i) + 1}`
    const v = values[i]
    if (!v) return `${where}, empty`
    if (givens[i]) return `${where}, ${v}, given`
    return v === solution[i] ? `${where}, ${v}` : `${where}, ${v}, incorrect`
  }

  const render = () => {
    const focusDigit = selected >= 0 ? values[selected] : 0
    for (let i = 0; i < 81; i++) {
      const cell = cells[i]!
      const v = values[i]!
      const isSel = i === selected
      const house =
        selected >= 0 && !isSel && (row(i) === row(selected) || col(i) === col(selected) || box(i) === box(selected))
      const same = !isSel && focusDigit !== 0 && v === focusDigit
      cell.classList.toggle('is-given', givens[i] !== 0)
      cell.classList.toggle('is-wrong', v !== 0 && v !== solution[i])
      cell.classList.toggle('is-sel', isSel)
      cell.classList.toggle('is-house', house && !same && !solved)
      cell.classList.toggle('is-same', same && !solved)
      cell.setAttribute('aria-selected', String(isSel))
      cell.setAttribute('aria-label', label(i))
      const text = v ? String(v) : ''
      if (digits[i]!.textContent !== text) digits[i]!.textContent = text
    }
    board.classList.toggle('has-sel', selected >= 0 && !solved)
    if (mistakesEl) {
      mistakesEl.textContent = String(mistakes)
      mistakesEl.classList.toggle('has-mistakes', mistakes > 0)
    }
    if (sel) sel.classList.toggle('is-wrong', selected >= 0 && values[selected] !== 0 && values[selected] !== solution[selected])
    for (const [d, button] of keys) {
      let placed = 0
      for (let i = 0; i < 81; i++) if (values[i] === d && solution[i] === d) placed++
      button.classList.toggle('is-done', placed === 9)
      button.setAttribute('aria-label', placed === 9 ? `Write ${d}, all nine placed` : `Write ${d}`)
    }
  }

  let glided = false
  const select = (i: number, focus: boolean) => {
    if (i < 0 || i > 80 || solved) return
    engage()
    if (selected >= 0) cells[selected]!.tabIndex = -1
    selected = i
    cells[i]!.tabIndex = 0
    if (sel) {
      if (!glided) {
        sel.classList.add('no-glide')
        glided = true
      }
      sel.style.setProperty('--r', String(row(i)))
      sel.style.setProperty('--c', String(col(i)))
      if (sel.classList.contains('no-glide')) {
        void sel.offsetWidth
        sel.classList.remove('no-glide')
      }
    }
    if (focus) cells[i]!.focus({ preventScroll: true })
    render()
  }

  const say = (message: string) => {
    if (!statusEl) return
    statusEl.textContent = ''
    window.setTimeout(() => {
      statusEl.textContent = message
    }, 30)
  }

  const closes = (i: number): ('row' | 'column' | 'box')[] => {
    const out: ('row' | 'column' | 'box')[] = []
    const check = (kind: 'row' | 'column' | 'box', n: number) => {
      if (unitCells(kind, n).every((j) => values[j] === solution[j])) out.push(kind)
    }
    check('row', row(i))
    check('column', col(i))
    check('box', box(i))
    return out
  }

  const ripple = (i: number, kinds: ('row' | 'column' | 'box')[]) => {
    if (reduceMotion()) return
    const seen = new Set<number>()
    for (const kind of kinds) {
      const n = kind === 'row' ? row(i) : kind === 'column' ? col(i) : box(i)
      for (const j of unitCells(kind, n)) seen.add(j)
    }
    for (const j of seen) {
      const distance = Math.max(Math.abs(row(j) - row(i)), Math.abs(col(j) - col(i)))
      const cell = cells[j]!
      cell.classList.remove('is-closing')
      cell.style.setProperty('--delay', `${distance * 40}ms`)
      void cell.offsetWidth
      cell.classList.add('is-closing')
    }
  }

  const finish = () => {
    solved = true
    pause()
    selected = -1
    root.dataset.state = 'solved'
    persist()
    render()
    if (solvedTime) solvedTime.textContent = clock(elapsed)
    if (solvedMistakes) solvedMistakes.textContent = mistakeLine(mistakes)
    const reveal = () => {
      if (pad) pad.hidden = true
      if (solvedEl) {
        solvedEl.hidden = false
        solvedEl.classList.add('is-arriving')
      }
    }
    if (reduceMotion()) {
      reveal()
    } else {
      for (let i = 0; i < 81; i++) cells[i]!.style.setProperty('--delay', `${(row(i) + col(i)) * 32}ms`)
      board.classList.add('is-washing')
      window.setTimeout(() => {
        board.classList.remove('is-washing')
        reveal()
      }, 16 * 32 + 700)
    }
    say(`Solved in ${spoken(elapsed)}. Q.E.D.`)
  }

  const place = (d: number) => {
    if (solved) return
    if (selected < 0) {
      say('Choose a cell first.')
      return
    }
    const i = selected
    if (givens[i]) {
      say('That cell is given.')
      return
    }
    if (values[i] === d) return
    engage()
    values[i] = d
    const wrong = d !== solution[i]
    if (wrong) mistakes++
    const digit = digits[i]!
    digit.classList.remove('is-new', 'is-off')
    void digit.offsetWidth
    digit.classList.add('is-new')
    if (wrong) digit.classList.add('is-off')
    render()
    persist()
    if (values.every((v, j) => v === solution[j])) {
      finish()
      return
    }
    if (wrong) {
      say(`${d} is not right there.`)
      return
    }
    const closed = closes(i)
    if (closed.length) {
      ripple(i, closed)
      const names = closed.map((k) => `${k} ${k === 'row' ? row(i) + 1 : k === 'column' ? col(i) + 1 : box(i) + 1}`)
      say(`${names.join(' and ')} complete.`.replace(/^./, (s) => s.toUpperCase()))
    }
  }

  const erase = () => {
    if (solved || selected < 0) return
    if (givens[selected]) {
      say('That cell is given.')
      return
    }
    if (!values[selected]) return
    values[selected] = 0
    render()
    persist()
  }

  // Input

  board.addEventListener('pointerdown', (event) => {
    const cell = (event.target as HTMLElement).closest<HTMLElement>('.cell')
    if (!cell) return
    event.preventDefault()
    select(Number(cell.dataset.i), true)
    dragging = event.pointerType === 'mouse'
  })
  board.addEventListener('pointerover', (event) => {
    if (!dragging) return
    const cell = (event.target as HTMLElement).closest<HTMLElement>('.cell')
    if (cell && Number(cell.dataset.i) !== selected) select(Number(cell.dataset.i), true)
  })
  window.addEventListener('pointerup', () => {
    dragging = false
  })
  window.addEventListener('pointercancel', () => {
    dragging = false
  })

  board.addEventListener('focusin', (event) => {
    const cell = (event.target as HTMLElement).closest<HTMLElement>('.cell')
    if (cell && Number(cell.dataset.i) !== selected) select(Number(cell.dataset.i), false)
  })

  board.addEventListener('keydown', (event) => {
    if (event.metaKey || event.ctrlKey || event.altKey) return
    const at = selected < 0 ? 40 : selected
    const move = (dr: number, dc: number) => {
      if (selected < 0) {
        select(40, true)
        return
      }
      const r = Math.min(8, Math.max(0, row(at) + dr))
      const c = Math.min(8, Math.max(0, col(at) + dc))
      select(r * 9 + c, true)
    }
    switch (event.key) {
      case 'ArrowUp':
        move(-1, 0)
        break
      case 'ArrowDown':
        move(1, 0)
        break
      case 'ArrowLeft':
        move(0, -1)
        break
      case 'ArrowRight':
        move(0, 1)
        break
      case 'Backspace':
      case 'Delete':
      case '0':
        erase()
        break
      default:
        if (/^[1-9]$/.test(event.key)) {
          place(Number(event.key))
          break
        }
        return
    }
    event.preventDefault()
  })

  if (pad) {
    // Keep keyboard focus on the board while the keypad is used with a pointer.
    pad.addEventListener('pointerdown', (event) => {
      if ((event.target as HTMLElement).closest('button')) event.preventDefault()
    })
    pad.addEventListener('click', (event) => {
      const button = (event.target as HTMLElement).closest<HTMLButtonElement>('button')
      if (!button) return
      if (button.dataset.erase !== undefined) erase()
      else if (button.dataset.digit) place(Number(button.dataset.digit))
    })
  }

  // A result worth sending to a rival: no spoilers, just the facts.
  if (share && navigator.clipboard && window.isSecureContext) {
    share.hidden = false
    share.addEventListener('click', () => {
      const text = [
        `Quod · Sudoku · Medium · ${dateLabel}`,
        `Solved in ${clock(elapsed)}, ${mistakes === 0 ? 'without a mistake' : `with ${mistakes} mistake${mistakes === 1 ? '' : 's'}`}. Q.E.D.`,
        'https://quod.app/#today',
      ].join('\n')
      navigator.clipboard.writeText(text).then(
        () => {
          share.textContent = 'Copied'
          say('Result copied.')
          window.setTimeout(() => {
            share.textContent = 'Copy result'
          }, 1800)
        },
        () => {
          share.textContent = 'Couldn’t copy'
          window.setTimeout(() => {
            share.textContent = 'Copy result'
          }, 1800)
        },
      )
    })
  }

  restart?.addEventListener('click', () => {
    values = givens.slice()
    elapsed = 0
    mistakes = 0
    solved = false
    started = false
    runningSince = null
    selected = -1
    root.dataset.state = 'ready'
    if (solvedEl) {
      solvedEl.hidden = true
      solvedEl.classList.remove('is-arriving')
    }
    if (pad) pad.hidden = false
    persist()
    render()
    showTime()
    cells[0]!.tabIndex = 0
    cells[0]!.focus({ preventScroll: true })
  })

  // First paint

  root.dataset.state = solved ? 'solved' : started ? 'paused' : 'ready'
  render()
  showTime()
  if (solved) {
    if (solvedTime) solvedTime.textContent = clock(elapsed)
    if (solvedMistakes) solvedMistakes.textContent = mistakeLine(mistakes)
    if (pad) pad.hidden = true
    if (solvedEl) solvedEl.hidden = false
  }
}

function boot(): void {
  startMark()
  start()
}

if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot)
else boot()
