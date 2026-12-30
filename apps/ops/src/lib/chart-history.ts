/** 개요 추이만 사용하는 이동 창. 원본 배열은 유지하고 보이는 구간만 다시 그린다. */
type Series = { name: string; color: string; type: 'bar' | 'line'; dashed?: boolean; values: (number | null)[] }
type History = { labels: string[]; ranges: string[]; series: Series[]; count: number }
export const clampStart = (start: number, length: number, count: number) => Math.max(0, Math.min(Math.max(0, length - count), Math.round(start)))
export function historyWindow(data: History, start: number) {
  const offset = clampStart(start, data.labels.length, data.count)
  return { offset, labels: data.labels.slice(offset, offset + data.count), series: data.series.map((s) => ({ ...s, values: s.values.slice(offset, offset + data.count) })) }
}
const escape = (value: string) => value.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!)
export function renderHistorySvg(labels: string[], series: Series[], hidden = new Set<string>()) {
  const W = 1100, H = 300, L = 44, R = 16, T = 24, B = 30
  const iw = W - L - R, ih = H - T - B, slot = iw / Math.max(1, labels.length)
  const max = Math.max(0, ...series.flatMap((s, index) => hidden.has(String(index)) ? [] : s.values.map((v) => v ?? 0)))
  const step = max <= 10 ? 2 : max <= 30 ? 5 : max <= 60 ? 10 : max <= 150 ? 25 : max <= 300 ? 50 : 100
  const top = max <= 0 ? 5 : (Math.floor(max / step) + 1) * step
  const x = (i: number) => L + (i + .5) * slot
  const y = (v: number) => T + ih - v / top * ih
  let svg = ''
  for (let i = 0; i <= 5; i++) {
    const tick = top * i / 5
    svg += `<line x1="${L}" x2="${W - R}" y1="${y(tick)}" y2="${y(tick)}" class="grid-line"/><text x="${L - 6}" y="${y(tick) + 4}" text-anchor="end" class="axis-tick">${Number.isInteger(tick) ? tick : tick.toFixed(1)}</text>`
  }
  series.forEach((s, index) => {
    const color = escape(s.color)
    svg += `<g data-s="${index}"${hidden.has(String(index)) ? ' style="display:none"' : ''}>`
    if (s.type === 'bar') {
      s.values.forEach((v, i) => { if (v != null && v > 0) svg += `<rect x="${x(i) - slot * .31}" y="${y(v)}" width="${slot * .62}" height="${Math.max(.5, y(0) - y(v))}" fill="${color}" rx="1.5"/>` })
    } else {
      let d = '', pen = false
      s.values.forEach((v, i) => { if (v == null) { pen = false; return }; d += `${pen ? 'L' : 'M'}${x(i)},${y(v)} `; pen = true })
      svg += `<path d="${d}" fill="none" stroke="${color}" stroke-width="2.2" stroke-linejoin="round"${s.dashed ? ' stroke-dasharray="4 3"' : ''}/>`
      const last = s.values.findLastIndex((v) => v != null)
      s.values.forEach((v, i) => { if (v != null && (v > 0 || i === last)) svg += `<circle cx="${x(i)}" cy="${y(v)}" r="${i === last ? 3.2 : 2.6}" fill="${i === last ? 'var(--surface)' : color}"${i === last ? ` stroke="${color}" stroke-width="2"` : ''}/>` })
    }
    svg += '</g>'
  })
  const every = Math.max(1, Math.ceil(labels.length / 10))
  labels.forEach((label, i) => { if (i === labels.length - 1 || (i % every === 0 && labels.length - 1 - i >= every / 2)) svg += `<text x="${x(i)}" y="${H - 8}" text-anchor="middle" class="axis-tick">${escape(label)}</text>` })
  return svg
}

/** 한 구간의 그림·툴팁 자료·기간 글자. 서버의 첫 화면과 브라우저의 이동이 같은 것을 쓴다. */
export function historyView(data: History, start: number, hidden?: Set<string>) {
  const { offset, labels, series } = historyWindow(data, start)
  const last = offset + data.count - 1
  return {
    offset,
    svg: renderHistorySvg(labels, series, hidden),
    spec: JSON.stringify({ kind: 'bars', w: 1100, L: 44, R: 16, dates: data.ranges.slice(offset, last + 1), series }),
    range: (data.ranges[offset]?.split(' ~ ')[0] ?? '') + ' ~ ' + (data.ranges[last]?.split(' ~ ')[1] ?? ''),
  }
}

export function bindHistoryCharts() {
  document.querySelectorAll<HTMLElement>('.history-trend[data-history]').forEach((root) => {
    if (root.dataset.bound) return
    root.dataset.bound = '1'
    const data: History = JSON.parse(root.dataset.history!)
    const chart = root.querySelector<HTMLElement>('.chart')!
    const svg = chart.querySelector('svg')!
    const slider = root.querySelector<HTMLInputElement>('.history-slider')!
    const range = root.querySelector<HTMLElement>('.history-range')!
    const prev = root.querySelector<HTMLButtonElement>('[data-history-prev]')!
    const next = root.querySelector<HTMLButtonElement>('[data-history-next]')!
    const latest = root.querySelector<HTMLButtonElement>('[data-history-latest]')!
    const end = Math.max(0, data.labels.length - data.count)
    let start = end
    const hidden = () => new Set(Array.from(root.querySelectorAll<HTMLElement>('.overview-legend button.off')).map((b) => b.dataset.series!))
    const hideTip = () => { chart.querySelector<HTMLElement>('.tip')!.hidden = true; chart.querySelector<HTMLElement>('.guide')!.style.display = 'none' }
    const render = (value: number) => {
      const view = historyView(data, value, hidden())
      start = view.offset
      svg.innerHTML = view.svg
      chart.dataset.chart = view.spec
      range.textContent = view.range
      slider.value = String(start)
      slider.setAttribute('aria-valuetext', range.textContent)
      prev.disabled = start === 0
      next.disabled = latest.disabled = start === end
      hideTip()
    }
    prev.addEventListener('click', () => render(start - Math.max(1, Math.floor(data.count / 2))))
    next.addEventListener('click', () => render(start + Math.max(1, Math.floor(data.count / 2))))
    latest.addEventListener('click', () => render(end))
    slider.addEventListener('input', () => render(Number(slider.value)))
    // ChartScript가 범례의 off 상태를 반영한 뒤 y축도 다시 맞춘다.
    root.querySelectorAll('.overview-legend button').forEach((b) => b.addEventListener('click', () => queueMicrotask(() => render(start))))
    chart.tabIndex = 0
    chart.setAttribute('role', 'group')
    chart.setAttribute('aria-label', '과거 추이 그래프. 좌우 방향키로 이동, Home으로 처음, End로 최신 구간')
    chart.addEventListener('keydown', (event) => {
      const target = event.key === 'ArrowLeft' ? start - 1 : event.key === 'ArrowRight' ? start + 1 : event.key === 'Home' ? 0 : event.key === 'End' ? end : null
      if (target === null) return
      event.preventDefault(); render(target)
    })
    let drag: { id: number; x: number; y: number; start: number; slot: number; active: boolean } | null = null
    chart.addEventListener('pointerdown', (event) => {
      if (event.button !== 0 || !event.isPrimary) return
      drag = { id: event.pointerId, x: event.clientX, y: event.clientY, start, slot: svg.getBoundingClientRect().width * (1040 / 1100) / Math.max(1, data.count), active: false }
    })
    chart.addEventListener('pointermove', (event) => {
      if (!drag || drag.id !== event.pointerId) return
      const dx = event.clientX - drag.x, dy = event.clientY - drag.y
      if (!drag.active && Math.abs(dx) < 5) return
      if (!drag.active && Math.abs(dy) > Math.abs(dx)) { drag = null; return }
      if (!drag.active) { chart.setPointerCapture(event.pointerId); drag.active = true; chart.classList.add('is-dragging') }
      render(drag.start - dx / drag.slot)
    })
    const finish = (event: PointerEvent) => {
      if (!drag || event.pointerId !== drag.id) return
      if (chart.hasPointerCapture(event.pointerId)) chart.releasePointerCapture(event.pointerId)
      drag = null; chart.classList.remove('is-dragging'); hideTip()
    }
    chart.addEventListener('pointerup', finish)
    chart.addEventListener('pointercancel', finish)
    chart.addEventListener('lostpointercapture', finish)
    chart.addEventListener('pointerleave', () => { if (drag && !drag.active) drag = null })
    let wheelRemainder = 0
    chart.addEventListener('wheel', (event) => {
      if (event.ctrlKey || (!event.shiftKey && Math.abs(event.deltaX) <= Math.abs(event.deltaY))) return
      const delta = event.shiftKey && !event.deltaX ? event.deltaY : event.deltaX
      event.preventDefault()
      wheelRemainder += delta * (event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? chart.clientWidth : 1)
      const slot = svg.getBoundingClientRect().width * (1040 / 1100) / Math.max(1, data.count)
      const move = Math.trunc(wheelRemainder / Math.max(1, slot))
      if (move) { render(start + move); wheelRemainder -= move * slot }
    }, { passive: false })
  })
}
