// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { bindCharts } from './chart-tip'

const NAME = '<b class="injected">이름</b>'
const chartHtml = (id: string) => `<div class="overview-legend"><button data-series="0"></button><button data-series="1"></button></div>
  <div class="chart" id="${id}"><svg><g data-s="0"></g></svg><div class="guide"></div><div class="tip" hidden></div></div>`
const setSpec = (id: string) => {
  const chart = document.getElementById(id)!
  chart.dataset.chart = JSON.stringify({ w: 100, L: 0, R: 0, dates: ['<i>1일</i>', '2일'], series: [{ name: NAME, color: '#fff', unit: '명', values: [3, null] }, { name: '가입', color: '#000', values: [5, 6] }] })
  return chart
}
const hover = (chart: HTMLElement, clientX: number) => {
  chart.dispatchEvent(new MouseEvent('mousemove', { clientX }))
  return chart.querySelector<HTMLElement>('.tip')!
}

describe('차트 툴팁', () => {
  beforeEach(() => {
    vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue({ left: 0, top: 0, width: 100, height: 50 } as DOMRect)
    document.body.innerHTML = chartHtml('a')
    setSpec('a')
    bindCharts()
  })

  it('이름과 날짜를 요소가 아니라 글자로만 보여 준다', () => {
    const tip = hover(document.getElementById('a')!, 10)
    expect(tip.hidden).toBe(false)
    expect(tip.querySelector('.injected')).toBeNull()
    expect(tip.querySelector('.tip-row')!.textContent).toBe(`${NAME}3명`)
    expect(tip.querySelector('.tip-date')!.textContent).toBe('<i>1일</i>')
  })

  it('범례로 끈 계열은 툴팁과 그림에서 빠지고, 값이 없으면 줄표를 보인다', () => {
    const chart = document.getElementById('a')!
    expect(hover(chart, 60).querySelector('b')!.textContent).toBe('—명')
    document.querySelector<HTMLElement>('button[data-series="0"]')!.click()
    expect([...hover(chart, 60).querySelectorAll('.tip-row')].map((row) => row.textContent)).toEqual(['가입6'])
    expect(chart.querySelector<SVGElement>('[data-s="0"]')!.style.display).toBe('none')
  })

  it('칸만 바꿔 끼운 뒤 새로 온 차트에도 붙는다', () => {
    document.body.innerHTML = chartHtml('b')
    const chart = setSpec('b')
    expect(hover(chart, 10).hidden).toBe(true)
    document.dispatchEvent(new CustomEvent('ops:partial'))
    expect(hover(chart, 10).hidden).toBe(false)
  })
})
