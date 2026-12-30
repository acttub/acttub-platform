/** 차트의 마우스 안내선·툴팁과, 범례로 계열을 끄고 켜는 동작. ChartScript.astro 가 부른다. */
type Spec = { w: number; L: number; R: number; dates: string[]; series: { name: string; color: string; unit?: string; values: (number | null)[] }[] }

const el = (tag: string, className: string, ...children: (Node | string)[]) => {
  const node = document.createElement(tag)
  node.className = className
  node.append(...children)
  return node
}

/** 이름과 날짜는 바깥에서 온 값일 수 있어 HTML 로 잇지 않고 글자로만 넣는다. */
function tipContent(spec: Spec, index: number, off: Set<string>, missing: string): Node[] {
  const rows = spec.series.flatMap((series, s) => {
    if (off.has(String(s))) return []
    const dot = document.createElement('i')
    dot.style.background = series.color
    const label = el('span', '', dot, series.name)
    return [el('div', 'tip-row', label, el('b', 'mono', `${series.values[index] ?? missing}${series.unit ?? ''}`))]
  })
  return [el('div', 'tip-date', spec.dates[index]), ...rows]
}

function bindChart(chart: HTMLElement) {
  if (chart.dataset.bound) return
  chart.dataset.bound = '1'
  const tip = chart.querySelector<HTMLElement>('.tip')
  const guide = chart.querySelector<HTMLElement>('.guide')
  if (!tip || !guide) return
  const off = new Set<string>()
  const hide = () => { tip.hidden = true; guide.style.display = 'none' }
  chart.addEventListener('mousemove', (event) => {
    if (chart.classList.contains('is-dragging')) { hide(); return }
    const spec: Spec | null = JSON.parse(chart.dataset.chart || 'null')
    if (!spec || !spec.dates.length) return
    const rect = chart.querySelector('svg')!.getBoundingClientRect()
    const scale = rect.width / spec.w
    const slot = (spec.w - spec.L - spec.R) / spec.dates.length
    const index = Math.floor(((event.clientX - rect.left) / scale - spec.L) / slot)
    if (!(index >= 0 && index < spec.dates.length)) { hide(); return }
    const box = chart.getBoundingClientRect()
    const px = rect.left - box.left + (spec.L + (index + 0.5) * slot) * scale
    guide.style.left = px + 'px'
    guide.style.top = (rect.top - box.top) + 'px'
    guide.style.height = rect.height + 'px'
    guide.style.display = 'block'
    tip.replaceChildren(...tipContent(spec, index, off, chart.closest('.history-trend') ? '기록 없음' : '—'))
    tip.hidden = false
    let left = px + 14
    if (left + tip.offsetWidth > chart.clientWidth) left = px - tip.offsetWidth - 14
    tip.style.left = Math.max(0, left) + 'px'
    let top = event.clientY - box.top - tip.offsetHeight - 12
    if (top < 0) top = event.clientY - box.top + 16
    tip.style.top = top + 'px'
  })
  chart.addEventListener('mouseleave', hide)
  // 바로 앞 범례의 버튼으로 계열을 끄고 켠다.
  const legend = chart.previousElementSibling
  if (!legend?.classList.contains('overview-legend')) return
  legend.querySelectorAll<HTMLElement>('button[data-series]').forEach((button) => {
    button.addEventListener('click', () => {
      const key = button.dataset.series!
      if (off.has(key)) off.delete(key); else off.add(key)
      button.classList.toggle('off', off.has(key))
      chart.querySelectorAll<SVGElement>(`[data-s="${key}"]`).forEach((node) => { node.style.display = off.has(key) ? 'none' : '' })
    })
  })
}

/** 지금 있는 차트에 붙이고, 칸만 바꿔 끼운 뒤(Admin.astro 의 data-partial) 새로 온 차트에도 붙인다. */
export function bindCharts() {
  const bind = () => document.querySelectorAll<HTMLElement>('.chart[data-chart]').forEach(bindChart)
  bind()
  document.addEventListener('ops:partial', bind)
}
