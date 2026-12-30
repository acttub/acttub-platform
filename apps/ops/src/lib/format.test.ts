import { expect, it } from 'vitest'
import { day, kstDate, num, pick, when, whenYear } from './format'

it('시각은 한국 시각으로, 값이 없으면 「—」, 못 읽는 글은 그대로 보인다', () => {
  expect(when('2026-10-17T15:30:00Z')).toBe('10. 18. 00:30')
  expect(whenYear('2026-10-17T14:59:00Z')).toBe('26. 10. 17. 23:59')
  expect(day('2026-10-17T15:30:00Z')).toBe('26. 10. 18.')
  expect([when(null), when(''), when('어제')]).toEqual(['—', '—', '어제'])
  expect(num(12345)).toBe('12,345')
})

it('한국 날짜로 자른다. UTC 15시는 다음 날이다', () => {
  expect(['2026-10-17T15:30:00+00:00', '2026-10-17T14:59:00Z', 'not a date'].map(kstDate)).toEqual(['2026-10-18', '2026-10-17', ''])
})

it('주소의 값은 고를 수 있는 것만 받는다. 물려받은 이름(toString)도 값이 아니다', () => {
  const read = (query: string) => pick(new URLSearchParams(query), 'unit', { day: '일', week: '주' }, 'day')
  expect(['unit=week', 'unit=year', 'unit=toString', ''].map(read)).toEqual(['week', 'day', 'day', 'day'])
})
