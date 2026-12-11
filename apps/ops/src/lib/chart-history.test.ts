import { describe, it, expect } from 'vitest'
import { clampStart, historyWindow, renderHistorySvg } from './chart-history'

describe('history chart', () => {
  const data = { labels: ['a', 'b', 'c', 'd'], ranges: ['a', 'b', 'c', 'd'], count: 2, series: [{ name: '가입', type: 'bar' as const, color: '#fff', values: [null, 0, 3, 4] }] }
  it('최신 구간을 유지하면서 양 끝을 넘지 않는다', () => {
    expect(clampStart(99, 4, 2)).toBe(2)
    expect(clampStart(-99, 4, 2)).toBe(0)
    expect(clampStart(2, 0, 2)).toBe(0)
    expect(historyWindow(data, 2).labels).toEqual(['c', 'd'])
  })
  it('과거 unknown은 0과 구분하고 원본을 변경하지 않는다', () => {
    expect(historyWindow(data, 0).series[0].values).toEqual([null, 0])
    expect(data.series[0].values).toEqual([null, 0, 3, 4])
  })
  it('누락된 선 구간을 연결하지 않고 숨긴 계열과 안전한 텍스트를 유지한다', () => {
    const svg = renderHistorySvg(['<tag>', 'b', 'c'], [{ name: 'actor', type: 'line', color: '#fff', values: [1, null, 3] }], new Set(['0']))
    expect(svg).toContain('&lt;tag&gt;')
    expect(svg).toContain('style="display:none"')
    expect(svg.match(/M/g)).toHaveLength(2)
    expect(svg).not.toMatch(/NaN|undefined/)
  })
})
