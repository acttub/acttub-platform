import { describe, it, expect } from 'vitest'
import { drawChart, type ChartSeries } from './chart-draw'
import { historyWindow } from './chart-history'

describe('history chart', () => {
  const data = { labels: ['a', 'b', 'c', 'd'], ranges: ['1일 ~ 1일', '2일 ~ 2일', '3일 ~ 3일', '4일 ~ 4일'], count: 2, series: [{ name: '가입', type: 'bar' as const, color: '#fff', values: [null, 0, 3, 4] }] }
  it('최신 구간을 유지하면서 양 끝을 넘지 않는다', () => {
    expect(historyWindow(data)).toMatchObject({ offset: 2, labels: ['c', 'd'], dates: ['3일 ~ 3일', '4일 ~ 4일'], range: '3일 ~ 4일' })
    expect(historyWindow(data, 99).offset).toBe(2)
    expect(historyWindow(data, -99).offset).toBe(0)
    expect(historyWindow({ labels: [], ranges: [], series: [], count: 2 }, 2)).toMatchObject({ offset: 0, range: ' ~ ' })
  })
  it('과거 unknown은 0과 구분하고 원본을 변경하지 않는다', () => {
    expect(historyWindow(data, 0).series[0].values).toEqual([null, 0])
    expect(data.series[0].values).toEqual([null, 0, 3, 4])
  })
})

describe('차트 그림', () => {
  const line = (values: ChartSeries['values'], rest = {}): ChartSeries => ({ name: 'actor', type: 'line', color: '#fff', values, ...rest })
  const bar = (name: string, values: number[], stack?: string): ChartSeries => ({ name, type: 'bar', color: `#${name}`, values, stack })
  /** 가장 위 눈금. */
  const topTick = (svg: string) => [...svg.matchAll(/text-anchor="end" class="axis-tick">([^<]+)/g)].at(-1)?.[1]
  const boxes = (svg: string) => [...svg.matchAll(/<rect x="([\d.]+)" y="([\d.]+)" width="[\d.]+" height="([\d.]+)"/g)].map(([, left, top, height]) => ({ left: Number(left), top: Number(top), height: Number(height) }))

  it('누락된 선 구간을 연결하지 않고 숨긴 계열과 안전한 텍스트를 유지한다', () => {
    const svg = drawChart('hero', ['<tag>', 'b', 'c'], [line([1, null, 3])], { hidden: new Set(['0']) })
    expect(svg).toContain('&lt;tag&gt;')
    expect(svg).toContain('style="display:none"')
    expect(svg.match(/M/g)).toHaveLength(2)
    expect(svg).not.toMatch(/NaN|undefined/)
  })
  it('세로축은 보이는 계열과 쌓은 막대의 합에 맞추고, 정해 준 값이 있으면 그것을 쓴다', () => {
    const series = [line([12, 40]), line([3, 4])]
    expect(topTick(drawChart('hero', ['a', 'b'], series))).toBe('50')
    expect(topTick(drawChart('hero', ['a', 'b'], series, { hidden: new Set(['0']) }))).toBe('6')
    expect(topTick(drawChart('mid', ['a'], [bar('a', [8], 's'), bar('b', [9], 's')]))).toBe('20')
    expect(topTick(drawChart('mid', ['a'], [bar('a', [8]), bar('b', [9])]))).toBe('10')
    expect(topTick(drawChart('mid', ['a'], [line([30])], { yMax: 100, unit: '%' }))).toBe('100%')
  })
  it('같은 stack 의 막대는 위로 쌓고, 다른 막대는 옆에 세운다', () => {
    const [low, high] = boxes(drawChart('mid', ['a'], [bar('a', [10], 's'), bar('b', [5], 's')], { yMax: 20 }))
    expect(high.left).toBe(low.left)
    expect(high.top + high.height).toBeCloseTo(low.top)
    const [first, second] = boxes(drawChart('mid', ['a'], [bar('a', [10]), bar('b', [5])], { yMax: 20 }))
    expect(second.left).toBeGreaterThan(first.left)
    expect(second.top + second.height).toBeCloseTo(first.top + first.height)
  })
})
