/**
 * The hero's voxel Q. CSS assembles it on load; this adds two small things:
 * a click rebuilds it, and a fine pointer leans the depth slivers by a few degrees.
 * Both stand down when the visitor prefers reduced motion.
 */

const SIZE = 100
const DEPTH = 31.5 // 0.42 × cube × 0.75, as in scripts/make-icon.swift
const LEAN = 0.3

export function startMark(): void {
  const tile = document.querySelector<HTMLElement>('[data-mark]')
  const svg = tile?.querySelector<SVGSVGElement>('svg')
  const top = svg?.querySelector<SVGPathElement>('#vq-top')
  const right = svg?.querySelector<SVGPathElement>('#vq-right')
  if (!tile || !svg || !top || !right) return

  const still = window.matchMedia('(prefers-reduced-motion: reduce)')

  tile.addEventListener('click', () => {
    if (still.matches) return
    svg.classList.remove('is-building')
    void svg.getBoundingClientRect()
    svg.classList.add('is-building')
  })

  if (!window.matchMedia('(hover: hover) and (pointer: fine)').matches) return
  const area = tile.closest('section') ?? tile

  let targetX = 0
  let targetY = 0
  let x = 0
  let y = 0
  let frame = 0

  const draw = () => {
    x += (targetX - x) * 0.16
    y += (targetY - y) * 0.16
    const dx = DEPTH * (1 + LEAN * x)
    const dy = DEPTH * (1 - LEAN * y)
    const far = (SIZE + dx).toFixed(2)
    top.setAttribute('d', `M0 0H${SIZE}L${far} ${(-dy).toFixed(2)}H${dx.toFixed(2)}Z`)
    right.setAttribute('d', `M${SIZE} 0L${far} ${(-dy).toFixed(2)}V${(SIZE - dy).toFixed(2)}L${SIZE} ${SIZE}Z`)
    frame = Math.abs(targetX - x) > 0.002 || Math.abs(targetY - y) > 0.002 ? requestAnimationFrame(draw) : 0
  }

  const aim = (nx: number, ny: number) => {
    targetX = Math.max(-1, Math.min(1, nx))
    targetY = Math.max(-1, Math.min(1, ny))
    if (!frame) frame = requestAnimationFrame(draw)
  }

  area.addEventListener('pointermove', (event) => {
    if (still.matches || (event as PointerEvent).pointerType !== 'mouse') return
    const box = tile.getBoundingClientRect()
    const e = event as PointerEvent
    aim((e.clientX - (box.left + box.width / 2)) / box.width, (e.clientY - (box.top + box.height / 2)) / box.height)
  })
  area.addEventListener('pointerleave', () => aim(0, 0))
}
