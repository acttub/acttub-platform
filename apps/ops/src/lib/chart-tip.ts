/** 차트의 마우스 안내선·말풍선과, 범례로 계열을 끄고 켜는 동작(TrendChart.astro). */
import type { ChartSpec } from './chart-draw'

const el = (tag: string, className: string, ...children: (Node | string)[]) => {
  const node = document.createElement(tag)
  node.className = className
  node.append(...children)
  return node
}

/** 이름과 날짜는 바깥에서 온 값일 수 있어 HTML 로 잇지 않고 글자로만 넣는다. */
function tipContent({ dates, series }: ChartSpec, index: number, off: Set<string>, missing: string): Node[] {
  const rows = series.filter((_, s) => !off.has(String(s))).map(({ name, color, unit = '', values }) => {
    const dot = document.createElement('i')
    dot.style.background = color
    return el('div', 'tip-row', el('span', '', dot, name), el('b', 'mono', `${values[index] ?? missing}${unit}`))
  })
  return [el('div', 'tip-date', dates[index]), ...rows]
}

/** 차트 바로 앞에 붙은 범례. 없는 차트도 있다. */
const legendOf = (chart: HTMLElement) => (chart.matches('.overview-legend + *') ? chart.previousElementSibling : null)

/** 범례에서 끈 계열의 순번. */
export const offSeries = (chart: HTMLElement): Set<string> =>
  new Set([...(legendOf(chart)?.querySelectorAll<HTMLElement>('button.off') ?? [])].map(({ dataset }) => dataset.series!))

export function hideTip(chart: HTMLElement): void {
  chart.querySelector<HTMLElement>('.tip')!.hidden = true
  chart.querySelector<HTMLElement>('.guide')!.style.display = 'none'
}

function showTip(chart: HTMLElement, { clientX, clientY }: MouseEvent): void {
  const spec: ChartSpec = JSON.parse(chart.dataset.chart!)
  const [box, plot] = [chart, chart.querySelector('svg')!].map((node) => node.getBoundingClientRect())
  const scale = plot.width / spec.w
  const slot = ((spec.w - spec.L - spec.R) / spec.dates.length) * scale
  const left = plot.left + spec.L * scale
  const index = Math.floor((clientX - left) / slot)
  if (chart.classList.contains('is-dragging') || spec.dates[index] === undefined) return hideTip(chart)

  const x = left - box.left + (index + 0.5) * slot
  const guide = chart.querySelector<HTMLElement>('.guide')!
  Object.assign(guide.style, { left: `${x}px`, top: `${plot.top - box.top}px`, height: `${plot.height}px`, display: 'block' })
  const tip = chart.querySelector<HTMLElement>('.tip')!
  tip.replaceChildren(...tipContent(spec, index, offSeries(chart), chart.closest('.history-trend') ? '기록 없음' : '—'))
  tip.hidden = false
  // 오른쪽이 좁으면 안내선 왼쪽에, 위가 좁으면 마우스 아래에 둔다.
  const right = x + 14
  const y = clientY - box.top
  const above = y - tip.offsetHeight - 12
  Object.assign(tip.style, {
    left: `${Math.max(0, right + tip.offsetWidth > chart.clientWidth ? x - tip.offsetWidth - 14 : right)}px`,
    top: `${above < 0 ? y + 16 : above}px`,
  })
}

function bindChart(chart: HTMLElement): void {
  chart.dataset.bound = '1'
  chart.addEventListener('mousemove', (event) => showTip(chart, event))
  chart.addEventListener('mouseleave', () => hideTip(chart))
  legendOf(chart)?.addEventListener('click', ({ target }) => {
    const button = (target as Element).closest<HTMLElement>('button[data-series]')
    if (!button) return
    const off = button.classList.toggle('off')
    chart.querySelectorAll<SVGElement>(`[data-s="${button.dataset.series}"]`).forEach((node) => { node.style.display = off ? 'none' : '' })
  })
}

/** 지금 있는 차트에 붙이고, 칸만 바꿔 끼운 뒤(Admin.astro 의 data-partial) 새로 온 차트에도 붙인다. */
export function bindCharts(): void {
  const bind = () => document.querySelectorAll<HTMLElement>('.chart[data-chart]:not([data-bound])').forEach(bindChart)
  bind()
  document.addEventListener('ops:partial', bind)
}
