/** 추이 차트 한 장을 SVG 글로 그린다. 서버의 첫 화면과 브라우저의 구간 이동(chart-history.ts)이 같은 것을 쓴다. */
export type ChartSeries = {
  name: string
  values: (number | null)[]
  color: string
  type: 'bar' | 'line'
  /** 같은 stack 이름끼리 막대를 쌓는다. */
  stack?: string
  dashed?: boolean
}
type Options = {
  yMax?: number
  unit?: string
  /** 세로 표시선 (예: 프롬프트 변경). */
  markers?: { index: number; label: string }[]
  /** 범례에서 끈 계열의 순번. 세로축은 남은 계열에 맞춘다. */
  hidden?: Set<string>
}

/** hero = 카드 한 줄 전체, mid = 반쪽 카드. ticks 는 가로 눈금 수, dates 는 아래에 적는 이름표 수다. */
export const CHART_SIZE = {
  hero: { W: 1100, H: 300, L: 44, R: 16, T: 24, B: 30, ticks: 5, dates: 10, stroke: 2.2, name: 'hero-chart' },
  mid: { W: 520, H: 170, L: 34, R: 8, T: 14, B: 26, ticks: 2, dates: 6, stroke: 1.8, name: 'edge-chart' },
}
export type ChartSize = keyof typeof CHART_SIZE

const escape = (value: string) => value.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!)

/** 가장 큰 값보다 한 칸 높은 눈금. */
function niceTop(most: number): number {
  if (most <= 0) return 5
  const step = most <= 10 ? 2 : most <= 30 ? 5 : most <= 60 ? 10 : most <= 150 ? 25 : most <= 300 ? 50 : 100
  return (Math.floor(most / step) + 1) * step
}

/** 값이 없는 곳에서 끊기는 선. */
export const linePath = (values: ChartSeries['values'], x: (index: number) => number, y: (value: number) => number): string =>
  values.map((value, i) => (value == null ? '' : `${values[i - 1] == null ? 'M' : 'L'}${x(i).toFixed(1)},${y(value).toFixed(1)}`)).filter(Boolean).join(' ')

export function drawChart(size: ChartSize, labels: string[], series: ChartSeries[], { yMax, unit = '', markers = [], hidden = new Set() }: Options = {}): string {
  const { W, H, L, R, T, B, ticks, dates, stroke } = CHART_SIZE[size]
  const slot = (W - L - R) / Math.max(1, labels.length)
  const x = (index: number) => L + (index + 0.5) * slot

  const bars = series.filter(({ type }) => type === 'bar')
  const stackOf = ({ stack, name }: ChartSeries) => stack ?? name
  const stacks = [...new Set(bars.map(stackOf))]
  const barWidth = (slot * 0.62) / stacks.length
  /** 막대가 올라앉는 높이. 같은 stack 에서 앞에 적힌 막대들의 합이고, 선은 0 이다. */
  const under = (one: ChartSeries, index: number) =>
    bars.slice(0, Math.max(0, bars.indexOf(one))).reduce((total, each) => total + (stackOf(each) === stackOf(one) ? each.values[index] ?? 0 : 0), 0)
  const shown = series.filter((_, s) => !hidden.has(String(s)))
  const top = yMax ?? niceTop(Math.max(0, ...shown.flatMap((one) => one.values.map((value, i) => under(one, i) + (value ?? 0)))))
  const y = (value: number) => H - B - (value / top) * (H - B - T)

  const bar = (one: ChartSeries, value: number, i: number) => {
    const [from, to] = [under(one, i), under(one, i) + value].map(y)
    const left = x(i) - slot * 0.31 + stacks.indexOf(stackOf(one)) * barWidth
    return `<rect x="${left}" y="${to}" width="${barWidth - (stacks.length > 1 ? 1 : 0)}" height="${Math.max(0.5, from - to)}" fill="${escape(one.color)}" rx="1.5"/>`
  }
  const line = ({ values, color, dashed }: ChartSeries) => {
    const last = values.findLastIndex((value) => value != null)
    const dot = (value: number | null, i: number) => {
      const at = `cx="${x(i)}" cy="${y(value ?? 0)}"`
      if (i === last) return `<circle ${at} r="3.2" fill="var(--surface)" stroke="${escape(color)}" stroke-width="2"/>`
      return value ? `<circle ${at} r="2.6" fill="${escape(color)}"/>` : ''
    }
    return `<path d="${linePath(values, x, y)}" fill="none" stroke="${escape(color)}" stroke-width="${stroke}" stroke-linejoin="round"${dashed ? ' stroke-dasharray="4 3"' : ''}/>${values.map(dot).join('')}`
  }

  const grid = Array.from({ length: ticks + 1 }, (_, k) => (top * k) / ticks).map((tick) =>
    `<line x1="${L}" x2="${W - R}" y1="${y(tick)}" y2="${y(tick)}" class="grid-line"/>` +
    `<text x="${L - 6}" y="${y(tick) + 4}" text-anchor="end" class="axis-tick">${Number.isInteger(tick) ? tick : tick.toFixed(1)}${escape(unit)}</text>`)
  const marks = markers.map(({ index, label }) => {
    const at = L + index * slot
    return `<line x1="${at}" x2="${at}" y1="${T}" y2="${H - B}" stroke="var(--warn)" stroke-dasharray="3 3"/><text x="${at + 4}" y="${T + 10}" class="chart-note v2-marker">${escape(label)}</text>`
  })
  const drawn = series.map((one, s) =>
    `<g data-s="${s}"${hidden.has(String(s)) ? ' style="display:none"' : ''}>${one.type === 'line' ? line(one) : one.values.map((value, i) => (value ? bar(one, value, i) : '')).join('')}</g>`)
  const [every, last] = [Math.max(1, Math.ceil(labels.length / dates)), labels.length - 1]
  const names = labels.map((label, i) =>
    i === last || (i % every === 0 && last - i >= every / 2) ? `<text x="${x(i)}" y="${H - 8}" text-anchor="middle" class="axis-tick">${escape(label)}</text>` : '')
  return [...grid, ...marks, ...drawn, ...names].join('')
}

/** 말풍선(chart-tip.ts)이 읽는 자료. dates 는 칸마다 말풍선 맨 위에 적을 글이다. */
export type ChartSpec = { w: number; L: number; R: number; dates: string[]; series: (Pick<ChartSeries, 'name' | 'values' | 'color'> & { unit?: string })[] }

export function chartSpec(size: ChartSize, dates: string[], series: ChartSeries[], unit = ''): string {
  const { W: w, L, R } = CHART_SIZE[size]
  return JSON.stringify({ w, L, R, dates, series: series.map(({ name, values, color }) => ({ name, values, color, unit })) } satisfies ChartSpec)
}
