/** 개요 추이의 구간 이동(HistoryTrend.astro). 원본 배열은 그대로 두고 보이는 구간만 다시 그린다. */
import { chartSpec, drawChart, type ChartSeries } from './chart-draw'
import { hideTip, offSeries } from './chart-tip'

/** ranges 는 칸마다 「시작일 ~ 끝일」, count 는 한 번에 보이는 칸 수다. */
export type History = { labels: string[]; ranges: string[]; series: ChartSeries[]; count: number }

/** `start` 번째 칸부터 보이는 구간. 양 끝을 넘지 않고, 안 주면 최신 구간이다. */
export function historyWindow({ labels, ranges, series, count }: History, start = Infinity) {
  const offset = Math.max(0, Math.min(labels.length - count, Math.round(start)))
  const cut = <T>(list: T[]) => list.slice(offset, offset + count)
  const dates = cut(ranges)
  return {
    offset,
    labels: cut(labels),
    dates,
    series: series.map((one) => ({ ...one, values: cut(one.values) })),
    range: `${dates[0]?.split(' ~ ')[0] ?? ''} ~ ${dates.at(-1)?.split(' ~ ')[1] ?? ''}`,
  }
}

export function bindHistory(root: HTMLElement): void {
  const find = <T extends Element = HTMLButtonElement>(selector: string) => root.querySelector<T>(selector)!
  const data: History = JSON.parse(root.dataset.history!)
  const chart = find<HTMLElement>('.chart')
  const svg = find('.chart svg')
  const slider = find<HTMLInputElement>('.history-slider')
  const range = find('.history-range')
  const [prev, next, latest] = [find('[data-history-prev]'), find('[data-history-next]'), find('[data-history-latest]')]
  const end = historyWindow(data).offset
  const half = Math.max(1, Math.floor(data.count / 2))
  let start = end
  const render = (to: number) => {
    const view = historyWindow(data, to)
    start = view.offset
    svg.innerHTML = drawChart('hero', view.labels, view.series, { hidden: offSeries(chart) })
    chart.dataset.chart = chartSpec('hero', view.dates, view.series)
    range.textContent = view.range
    slider.value = String(start)
    slider.setAttribute('aria-valuetext', view.range)
    prev.disabled = start === 0
    next.disabled = latest.disabled = start === end
    hideTip(chart)
  }
  prev.addEventListener('click', () => render(start - half))
  next.addEventListener('click', () => render(start + half))
  latest.addEventListener('click', () => render(end))
  slider.addEventListener('input', () => render(Number(slider.value)))
  // 범례를 끄고 켜면(chart-tip.ts 가 범례에서 먼저 받는다) 남은 계열에 세로축을 다시 맞춘다.
  root.addEventListener('click', ({ target }) => { if ((target as Element).closest('.overview-legend')) render(start) })

  chart.tabIndex = 0
  chart.setAttribute('role', 'group')
  chart.setAttribute('aria-label', '과거 추이 그래프. 좌우 방향키로 이동, Home으로 처음, End로 최신 구간')
  chart.addEventListener('keydown', (event) => {
    const to = new Map([['ArrowLeft', start - 1], ['ArrowRight', start + 1], ['Home', 0], ['End', end]]).get(event.key)
    if (to === undefined) return
    event.preventDefault()
    render(to)
  })

  /** 화면에서 칸 하나의 너비. */
  const slot = () => (svg.getBoundingClientRect().width * (1040 / 1100)) / data.count
  let drag: { id: number; x: number; y: number; start: number } | null = null
  chart.addEventListener('pointerdown', ({ button, isPrimary, pointerId, clientX, clientY }) => {
    if (button === 0 && isPrimary) drag = { id: pointerId, x: clientX, y: clientY, start }
  })
  chart.addEventListener('pointermove', ({ pointerId, clientX, clientY }) => {
    if (drag?.id !== pointerId) return
    const [dx, dy] = [clientX - drag.x, clientY - drag.y]
    if (!chart.classList.contains('is-dragging')) {
      if (Math.abs(dx) < 5) return
      if (Math.abs(dy) > Math.abs(dx)) { drag = null; return }
      chart.setPointerCapture(pointerId)
      chart.classList.add('is-dragging')
    }
    render(drag.start - dx / slot())
  })
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture', 'pointerleave'] as const) {
    chart.addEventListener(type, ({ pointerId }) => {
      if (drag?.id !== pointerId) return
      drag = null
      chart.classList.remove('is-dragging')
      hideTip(chart)
    })
  }
  let rest = 0
  chart.addEventListener('wheel', (event) => {
    const { ctrlKey, shiftKey, deltaX, deltaY, deltaMode } = event
    if (ctrlKey || (!shiftKey && Math.abs(deltaX) <= Math.abs(deltaY))) return
    event.preventDefault()
    rest += (deltaX || deltaY) * [1, 16, chart.clientWidth][deltaMode] // 픽셀, 줄, 화면 단위
    const cells = Math.trunc(rest / slot())
    if (!cells) return
    rest -= cells * slot()
    render(start + cells)
  }, { passive: false })
}
