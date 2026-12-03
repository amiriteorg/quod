/**
 * Today's fastest ranked times for the level shown in the proof, from the public board. Names are
 * set as text, never as HTML. Players chose a public profile; the photo appears only if they set one.
 */
import { LEVEL_EVENT } from './proof.ts'

const API = 'https://api.quod.app/v1'
const COLORS = new Set(['tangerine', 'amber', 'coral', 'rose', 'iris', 'ocean', 'mint', 'graphite'])

type Entry = {
  rank: number
  username: string
  avatar?: { color?: string; imageVersion?: string | null }
  seconds: number
  mistakes: number
}

function clock(seconds: number): string {
  const h = Math.floor(seconds / 3600)
  const m = Math.floor((seconds % 3600) / 60)
  const s = String(seconds % 60).padStart(2, '0')
  return h ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`
}

function avatar(entry: Entry): HTMLElement {
  const color = COLORS.has(entry.avatar?.color ?? '') ? entry.avatar!.color : 'tangerine'
  const wrap = document.createElement('span')
  wrap.className = `who-avatar av-${color}`
  wrap.textContent = entry.username.slice(0, 1).toUpperCase()
  const version = entry.avatar?.imageVersion
  if (version) {
    const img = document.createElement('img')
    img.src = `${API}/users/${encodeURIComponent(entry.username)}/avatar?v=${encodeURIComponent(version)}`
    img.alt = ''
    img.loading = 'lazy'
    img.decoding = 'async'
    img.addEventListener('load', () => wrap.classList.add('has-photo'))
    img.addEventListener('error', () => img.remove())
    wrap.append(img)
  }
  return wrap
}

export function startFastest(): void {
  const list = document.querySelector<HTMLOListElement>('[data-fastest]')
  const note = document.querySelector<HTMLElement>('[data-fastest-note]')
  if (!list) return
  let request = 0

  function say(message: string) {
    list!.replaceChildren()
    if (note) note.textContent = message
  }

  async function load(date: string, level: string) {
    const mine = ++request
    say('Loading today’s times…')
    try {
      const res = await fetch(`${API}/public/leaderboards/${date}/${level}?limit=5`, { headers: { Accept: 'application/json' } })
      if (!res.ok) throw new Error(String(res.status))
      const body = (await res.json()) as { total?: number; entries?: Entry[] }
      if (mine !== request) return
      const entries = Array.isArray(body.entries) ? body.entries : []
      if (!entries.length) return say('No ranked times yet today. The board is yours.')
      list!.replaceChildren(
        ...entries.map((entry) => {
          const li = document.createElement('li')
          const rank = document.createElement('span')
          rank.className = 'who-rank'
          rank.textContent = String(entry.rank)
          const name = document.createElement('span')
          name.className = 'who-name'
          name.textContent = entry.username
          const time = document.createElement('span')
          time.className = 'who-time'
          time.textContent = clock(entry.seconds)
          li.append(rank, avatar(entry), name, time)
          return li
        }),
      )
      const total = body.total ?? entries.length
      if (note) note.textContent = total > entries.length ? `${total} ranked times today, without hints.` : 'Ranked times today, without hints.'
    } catch {
      if (mine === request) say('The leaderboard is out of reach right now.')
    }
  }

  document.addEventListener(LEVEL_EVENT, (event) => {
    const { level, date } = (event as CustomEvent<{ level: string; date: string }>).detail
    void load(date, level)
  })
}
