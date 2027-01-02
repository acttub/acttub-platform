import { expect, it } from 'vitest'
import { dayTicks, periodChoices, readPeriod } from './period'

const END = '2026-12-25'
const read = (search: string) => {
  const { key, label, from, to, before, beforeWord, nowWord } = readPeriod(new URLSearchParams(search), END)
  return [key, label, `${from}~${to}`, `${before.from}~${before.to}`, beforeWord, nowWord]
}

it('기본은 지난 7일이고 바로 앞 7일과 견준다', () => {
  expect(read('')).toEqual(['', '지난 7일', '2026-12-19~2026-12-25', '2026-12-12~2026-12-18', '앞 주', '이번 주'])
})

it('고른 기간만큼 앞을 견준다', () => {
  expect(read('p=28')).toEqual(['28', '지난 28일', '2026-11-28~2026-12-25', '2026-10-31~2026-11-27', '앞 28일', '이 기간'])
  expect(read('p=month')).toEqual(['month', '이번 달', '2026-12-01~2026-12-25', '2026-11-06~2026-11-30', '앞 25일', '이 기간'])
  expect(read('p=last')).toEqual(['last', '지난달', '2026-11-01~2026-11-30', '2026-10-02~2026-10-31', '앞 30일', '이 기간'])
})

it('고른 날짜는 주소 하나로 이어 쓸 수 있게 적고, 아직 안 온 날은 오늘까지로 줄인다', () => {
  expect(read('from=2026-11-10&to=2026-11-30')[0]).toBe('2026-11-10~2026-11-30')
  expect(read('p=2026-11-10~2026-11-30').slice(1, 3)).toEqual(['11월 10일–11월 30일', '2026-11-10~2026-11-30'])
  expect(read('p=2026-12-20~2026-12-31')[2]).toBe('2026-12-20~2026-12-25')
})

it('틀린 값은 기본으로 본다', () => {
  for (const search of ['p=x', 'p=2026-13-01~2026-13-02', 'p=2026-12-10~2026-12-01', 'p=2027-01-01~2027-01-02', 'p=2026-12-01~2026-12-02~3', 'p=__proto__']) expect(read(search)[1], search).toBe('지난 7일')
})

it('고르는 칸에는 네 가지를 둔다', () => {
  expect(periodChoices(END).map(({ key, label }) => [key, label])).toEqual([['', '지난 7일'], ['28', '지난 28일'], ['month', '이번 달'], ['last', '지난달']])
})

it('그래프 아래에는 한 주면 요일을, 더 길면 날짜를 적는다', () => {
  expect(dayTicks({ from: '2026-12-19', days: 7 }, END)).toEqual(['19 토', '20 일', '21 월', '22 화', '23 수', '24 목', '오늘'])
  expect(dayTicks({ from: '2026-12-01', days: 8 }, END).slice(0, 2)).toEqual(['12/1', '12/2'])
})
