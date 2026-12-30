import { describe, expect, it } from 'vitest'
import { rowWindow } from './row-window'

const rows = Array.from({ length: 250 }, (_, index) => index)
const at = (query: string) => new URL(`https://ops.example.test/ops/session-rows${query}`)

describe('rowWindow', () => {
  it('처음에는 앞 100행만 보여 주고, 다른 조건과 칸 위치를 지킨 「더 보기」 주소를 준다', () => {
    const view = rowWindow(rows, at('?platform=앱'), { anchor: '#rows' })
    expect(view.shown).toEqual(rows.slice(0, 100))
    expect(view).toMatchObject({ total: 250, nextCount: 100 })
    const more = new URL(view.moreHref!, at(''))
    expect([more.searchParams.get('platform'), more.searchParams.get('rows'), more.hash]).toEqual(['앱', '200', '#rows'])
  })

  it('마지막 묶음까지 가면 주소를 주지 않는다', () => {
    expect(rowWindow(rows, at('?rows=200'))).toMatchObject({ nextCount: 50 })
    expect(rowWindow(rows, at('?rows=300'))).toMatchObject({ shown: rows, moreHref: null, nextCount: 0 })
  })

  it('이상한 값은 100행으로 본다', () => {
    for (const value of ['-5', '0', 'abc', '', 'Infinity']) expect(rowWindow(rows, at(`?rows=${value}`)).shown).toHaveLength(100)
  })

  it('다른 이름과 크기로도 나누고, 한 화면의 상한에서 멈춘다', () => {
    const cards = (query: string) => rowWindow(rows, at(query), { param: 'show', step: 30, max: 120 })
    expect([cards('').shown.length, cards('?show=60').shown.length, cards('?show=999').shown.length]).toEqual([30, 60, 120])
    expect(cards('?show=60').moreHref).toBe('/ops/session-rows?show=90')
    expect(cards('?show=120').moreHref).toBeNull()
  })
})
