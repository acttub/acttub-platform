import { expect, it } from 'vitest'
import { dayTrouble, lengthOf, tidyLine } from './challenge-form'

const today = '2026-12-25'
const taken = [{ day: '2026-12-29', line: '식은 건 국이 아니야.' }, { day: '2026-12-26', line: '그래서 나는 짐을 안 풀었어, 이번엔.' }]
const check = (day: string, days = 14, more = taken) => dayTrouble(day, { days, today, taken: more })

it('이미 대사가 있는 날이면 그 대사와 한 주씩 뒤의 빈 날을 알려 준다', () => {
  expect(check('2026-12-28')).toBeNull()
  expect(check('2026-12-29')).toBe('12월 29일에는 이미 「식은 건 국이 아니야.」가 있어요. 가장 가까운 빈 날은 1월 5일이에요.')
  expect(check('2026-12-26')).toBe('12월 26일에는 이미 「그래서 나는 짐을 안 풀었어, 이번엔.」이 있어요. 가장 가까운 빈 날은 1월 2일이에요.')
})
it('빈 날이 챌린지가 끝난 뒤면 그날을 권하지 않는다', () => {
  expect(check('2026-12-29', 7)).toBe('12월 29일에는 이미 「식은 건 국이 아니야.」가 있어요. 다른 날을 골라 주세요.')
})
it('지난 날과 챌린지가 끝난 뒤의 날은 고를 수 없다. 끝나면 이번 주 대사로 나오지 않는다', () => {
  expect(check('2026-12-24')).toBe('지난 날은 고를 수 없어요.')
  expect(check('2026-12-31', 7)).toBeNull()
  expect(check('2027-01-01', 7)).toBe('7일 동안 열면 1월 1일에 끝나요. 12월 31일까지 골라 주세요.')
})
it('대사의 글자는 서버처럼 공백을 한 칸으로 줄이고 그림 글자를 하나로 센다', () => {
  expect(lengthOf(tidyLine('  가 \n\n 나😀 '))).toBe(4)
})
