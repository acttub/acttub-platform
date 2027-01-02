/** 챌린지 열기 화면과 그 값을 받는 주소가 함께 쓰는 규칙. 한도는 docs/specs/challenge/create.md 의 것이다. */
import { addDays } from './days'
import { dayWord, josa } from './words'

export const LINE_MAX = 200
export const DURATIONS = [7, 14] as const

/** 서버처럼 공백을 한 칸으로 줄인 대사. 글자 수도 이것으로 센다. */
export const tidyLine = (text: string): string => text.trim().replace(/\s+/g, ' ')
export const lengthOf = (text: string): number => [...text].length

/** 이미 첫날을 정한 대사. */
export type Taken = { day: string; line: string }

/** 이 날을 「이번 주 대사」 첫날로 쓸 수 없는 까닭. 쓸 수 있으면 null 이다. 챌린지는 여는 순간 시작한다. */
export function dayTrouble(day: string, { days, today, taken }: { days: number; today: string; taken: Taken[] }): string | null {
  const end = addDays(today, days)
  if (day < today) return '지난 날은 고를 수 없어요.'
  if (day >= end) return `${days}일 동안 열면 ${dayWord(end, today)}에 끝나요. ${dayWord(addDays(end, -1), today)}까지 골라 주세요.`
  const same = taken.find((row) => row.day === day)
  if (!same) return null
  // 대사는 한 주씩 보이므로 한 주씩 뒤에서 빈 날을 찾는다.
  let free = addDays(day, 7)
  while (taken.some((row) => row.day === free)) free = addDays(free, 7)
  const found = `${dayWord(day, today)}에는 이미 「${same.line}」${josa(same.line.replace(/[^가-힣]+$/, ''), '이', '가').slice(-1)} 있어요.`
  return free < end ? `${found} 가장 가까운 빈 날은 ${dayWord(free, today)}이에요.` : `${found} 다른 날을 골라 주세요.`
}
