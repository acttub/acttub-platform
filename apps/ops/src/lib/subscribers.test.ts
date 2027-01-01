import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { countSubscribers, dueWord, inState, perPeople, personLabel, readSubscribers, subscriptionState, type Subscriber } from './subscribers'

function sub(over: Partial<Subscriber>): Subscriber {
  return {
    actor: 'aaaaaaaa', name: null, nickname: null, is_team: false, signed_up_at: null, provider: 'apple',
    plan: 'monthly', amount: 3900, status: 'active', pro_now: true, period_start: null, period_end: null,
    canceled_at: null, subscribed_at: '2026-11-01T04:39:00Z', paid_amount: 0, paid_count: 0, ...over,
  }
}
const now = Date.parse('2026-12-25T05:20:00Z')
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

describe('subscribers', () => {
  it('해지했어도 기간이 남으면 곧 끝나는 Pro 로 본다', () => {
    expect(subscriptionState({ status: 'canceled', pro_now: true })).toBe('ending')
    expect(subscriptionState({ status: 'canceled', pro_now: false })).toBe('ended')
    expect(subscriptionState({ status: 'past_due', pro_now: false })).toBe('past_due')
    expect(subscriptionState({ status: 'past_due', pro_now: true })).toBe('past_due')
    expect(subscriptionState({ status: 'active', pro_now: true })).toBe('subscribed')
  })

  it('장부로 지금과 한 달 전의 Pro, 이번 달과 지난달의 시작·해지를 세고 팀은 뺀다', () => {
    const counts = countSubscribers([
      sub({ subscribed_at: '2026-12-03T00:00:00Z' }),
      sub({ subscribed_at: '2026-10-30T00:00:00Z', status: 'canceled', canceled_at: '2026-12-15T00:00:00Z', period_end: '2026-12-30T00:00:00Z' }),
      sub({ subscribed_at: '2026-10-01T00:00:00Z', status: 'expired', pro_now: false, canceled_at: '2026-11-20T00:00:00Z', period_end: '2026-12-01T00:00:00Z' }),
      sub({ subscribed_at: '2026-11-20T00:00:00Z', is_team: true }),
    ], ['2026-10-01T00:00:00Z', '2026-12-20T00:00:00Z'], now)
    expect(counts).toEqual({ pro: { now: 2, before: 2 }, people: { now: 2, before: 1 }, started: { now: 1, before: 0 }, canceled: { now: 1, before: 1 } })
  })

  it('끝나는 날이 가까운 것부터, 끝난 것은 최근 것부터 보여 준다', () => {
    const rows = [sub({ actor: 'late', period_end: '2027-01-09T00:00:00Z' }), sub({ actor: 'soon', period_end: '2026-12-27T00:00:00Z' }), sub({ actor: 'team', is_team: true })]
    expect(inState(rows, 'subscribed').map((row) => row.actor)).toEqual(['soon', 'late'])
    const over = rows.map((row) => ({ ...row, status: 'expired', pro_now: false }))
    expect(inState(over, 'ended').map((row) => row.actor)).toEqual(['late', 'soon'])
  })

  it('먼 내년에만 내년이라고 적는다', () => {
    expect(dueWord('2027-01-09T03:00:00Z', now)).toBe('1월 9일')
    expect(dueWord('2027-12-03T03:00:00Z', now)).toBe('12월 3일(내년)')
    expect(dueWord(null, now)).toBe('—')
  })

  it('비율은 사람 수로 적는다', () => {
    expect([perPeople(24, 1284), perPeople(3, 1000), perPeople(0, 50), perPeople(0, 0)]).toEqual(['100명에 2명', '1,000명에 3명', '100명에 0명', '—'])
  })

  it('이름 → 닉네임 → 팀 목록 → 가명 순으로 사람을 표시한다', () => {
    const team = new Map([['bbbbbbbb', '최우영']])
    expect(personLabel({ actor: 'aaaaaaaa', name: '홍길동', nickname: '길동' }, team)).toBe('홍길동')
    expect(personLabel({ actor: 'aaaaaaaa', name: null, nickname: '길동' }, team)).toBe('길동')
    expect(personLabel({ actor: 'bbbbbbbb', name: null, nickname: null }, team)).toBe('최우영')
    expect(personLabel({ actor: 'aaaaaaaa', name: null, nickname: null }, team)).toBe('배우 aaaaaaaa')
  })

  it('팀 가명을 붙여 부르고, 형식이 다르면 던진다', async () => {
    const { call } = fakeApi({ subscriptions: [] })
    await expect(readSubscribers()).rejects.toThrow('응답 형식이 예상과 다르다')
    expect(call().url.searchParams.get('team_actors')).toBe('aaaaaaaa,배우 bbbbbbbb')
  })
})
