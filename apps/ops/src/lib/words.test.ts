import { expect, it } from 'vitest'
import { clock, dayWord, fullWhen, josa, lengthWord, people, spanWord, whenWord } from './words'

const NOW = Date.parse('2026-12-25T14:20:00+09:00')
const ago = (hours: number) => new Date(NOW - hours * 3_600_000).toISOString()

it('때는 오늘과 어제만 시각을 붙이고 해가 다르면 연도를 적는다', () => {
  expect([0.5, 20, 50, 24 * 400].map((hours) => whenWord(ago(hours), NOW))).toEqual(['오늘 13:50', '어제 18:20', '12월 23일', '2025년 11월 20일'])
  expect(whenWord(null, NOW)).toBe('—')
  expect(fullWhen(ago(50), NOW)).toBe('12월 23일 12:20')
  expect([dayWord('2027-01-09', '2026-12-25'), dayWord('2027-09-09', '2026-12-25'), dayWord('2026-01-01', '2026-12-25')]).toEqual(['1월 9일', '2027년 9월 9일', '1월 1일'])
})

it('지난 만큼은 작은 수만 우리말로 센다', () => {
  expect([0, 0.5, 2, 5, 23, 24, 50, 24 * 5].map((hours) => spanWord(hours * 3_600_000))).toEqual(['1분', '30분', '두 시간', '5시간', '23시간', '하루', '이틀', '5일'])
})

it('걸린 시간과 영상 길이', () => {
  expect([0, 48, 60, 380].map(lengthWord)).toEqual(['0초', '48초', '1분', '6분 20초'])
  expect([48_000, 178_400].map(clock)).toEqual(['0:48', '2:58'])
})

it('모르는 수는 0 으로 적지 않는다', () => {
  expect([null, undefined, 0, 1284].map(people)).toEqual(['—', '—', '0명', '1,284명'])
})

it('받침에 맞는 조사를 붙인다', () => {
  expect(['영상', '챌린지', 'Meta'].map((word) => josa(word, '이', '가'))).toEqual(['영상이', '챌린지가', 'Meta가'])
})
