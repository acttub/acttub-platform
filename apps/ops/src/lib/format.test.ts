import { expect, it } from 'vitest'
import { kstDate, kstTime } from './days'
import { fixed, num, pick, won } from './format'

it('숫자는 세 자리마다 끊고, 값이 없으면 0이 아니라 「—」로 적는다', () => {
  expect([num(12345), won(1234.6), won(0), fixed(1.25, 1, '초')]).toEqual(['12,345', '1,235원', '0원', '1.3초'])
  expect([won(null), won('1'), fixed(null, 1, '초')]).toEqual(['—', '—', '—'])
})

it('한국 날짜로 자른다. UTC 15시는 다음 날이다', () => {
  expect([null, undefined, 0].map(kstDate)).toEqual([null, null, '1970-01-01'])
  expect(['2026-10-17T15:30:00+00:00', '2026-10-17T14:59:00Z', 'not a date'].map(kstDate)).toEqual(['2026-10-18', '2026-10-17', null])
  expect([kstTime('2026-10-17T15:30:00Z'), kstTime(''), kstTime('not a date')]).toEqual(['00:30', '—', '—'])
})

it('주소의 값은 고를 수 있는 것만 받는다. 물려받은 이름(toString)도 값이 아니다', () => {
  const read = (query: string) => pick(new URLSearchParams(query), 'unit', { day: '일', week: '주' }, 'day')
  expect(['unit=week', 'unit=year', 'unit=toString', ''].map(read)).toEqual(['week', 'day', 'day', 'day'])
})
