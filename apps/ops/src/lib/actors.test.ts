import { expect, it } from 'vitest'
import { candidateNote, comeWord, findActors, lastCame, underName, type Actor } from './actors'
import type { Use } from './uses'

const NOW = Date.parse('2026-12-25T05:20:00Z')
const actor = (change: Partial<Actor> = {}): Actor => ({
  code: 'aaaaaaaa', name: '보기 배우', label: '보기 배우', plan: null, advisor: false, team: false, device: 'iPhone', from: null,
  signupAt: '2026-12-11T10:00:00Z', client: null, days: [], uses: [], week: [], before: [], ...change,
})
const use = { activity_id: 'reading:r1', feature: 'reading', created_at: '2026-12-25T05:12:00Z' } as Use

it('띄어쓰기와 대소문자를 가리지 않고 이름의 일부나 배우 번호의 앞부분으로 찾는다', () => {
  const nameless = actor({ code: '3f9a52c6', name: null, label: '배우 3f9a' })
  const all = [actor(), nameless]
  const found = (asked: string) => findActors(all, asked).map(({ code }) => code)
  expect([found('기배'), found('배우 3F9A'), found('3f9'), found('52c6'), found('없는 이름')]).toEqual([['aaaaaaaa'], ['3f9a52c6'], ['3f9a52c6'], [], []])
  expect(findActors(all, ' ')).toBe(all)
})

it('이름 아래에는 아는 것만 적는다', () => {
  expect([actor({ plan: 'pro' }), actor({ name: null, device: '' }), actor({ team: true, plan: 'past_due' })].map(underName)).toEqual(['Pro · iPhone', '이름 없음', '팀 · 결제가 안 됨 · iPhone'])
  expect([actor({ plan: 'pro', uses: [use] }), actor({ advisor: true }), actor({ signupAt: null })].map((each) => candidateNote(each, NOW)))
    .toEqual(['Pro · 오늘 14:12에 리딩', '자문단 · 12월 11일에 가입 · 아직 연습 없음', '아직 연습 없음'])
})

it('마지막으로 온 날에 연습했으면 시각까지, 들어오기만 했으면 날만 적는다', () => {
  expect([{ uses: [use], days: ['2026-12-25'] }, { uses: [{ ...use, created_at: '2026-12-20T05:00:00Z' }], days: ['2026-12-20', '2026-12-23'] }, { uses: [use] }, {}].map((change) => lastCame(actor(change), NOW)))
    .toEqual(['오늘 14:12', '12월 23일', '오늘 14:12', null])
})

it('연습하지 않은 배우가 얼마나 왔는지 말한다', () => {
  expect([comeWord(actor({ days: ['2026-12-11'] })), comeWord(actor({ device: '웹' })), comeWord(actor({ days: ['2026-12-11', '2026-12-12'] }))])
    .toEqual(['가입한 날 앱을 한 번 열고 다시 오지 않았어요', '가입한 날 웹을 한 번 열고 다시 오지 않았어요', '가입한 뒤 2일 들어왔지만 연습은 하지 않았어요'])
})
