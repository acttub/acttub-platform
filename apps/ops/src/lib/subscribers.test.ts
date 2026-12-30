import { describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { personLabel, readSubscribers, sortSubscriptions, subscriptionState, summarize, type Subscriber } from './subscribers'

function sub(over: Partial<Subscriber>): Subscriber {
  return {
    actor: 'aaaaaaaa', name: null, nickname: null, is_team: false, signed_up_at: null, provider: 'apple',
    plan: 'monthly', amount: 3900, status: 'active', pro_now: true, period_start: null, period_end: null,
    canceled_at: null, subscribed_at: '2026-11-01T04:39:00Z', paid_amount: 0, paid_count: 0, ...over,
  }
}

describe('subscribers', () => {
  it('해지했어도 기간이 남으면 Pro 로 센다', () => {
    expect(subscriptionState({ status: 'canceled', pro_now: true })).toBe('canceled_pro')
    expect(subscriptionState({ status: 'canceled', pro_now: false })).toBe('ended')
    expect(subscriptionState({ status: 'past_due', pro_now: false })).toBe('past_due')
    expect(subscriptionState({ status: 'past_due', pro_now: true })).toBe('past_due')
    expect(subscriptionState({ status: 'active', pro_now: true })).toBe('subscribed')
  })

  it('팀 제외 Pro 수를 따로 센다', () => {
    const summary = summarize({
      subscriptions: [sub({}), sub({ actor: 'bbbbbbbb', is_team: true, status: 'canceled' }), sub({ status: 'expired', pro_now: false })],
      grants: [{ actor: 'c', name: null, nickname: null, is_team: false, reason: 'x', starts_at: '', ends_at: '', state: 'scheduled' }],
    })
    expect(summary).toMatchObject({ proNow: 2, proNowOutside: 1, subscribed: 1, canceledPro: 1, ended: 1, grantsScheduled: 1, grantsActive: 0 })
  })

  it('지금 Pro 인 구독을 먼저 보여준다', () => {
    const rows = sortSubscriptions([
      sub({ actor: 'old', status: 'expired', pro_now: false, subscribed_at: '2026-11-02T00:00:00Z' }),
      sub({ actor: 'cancel', status: 'canceled', subscribed_at: '2026-10-30T00:00:00Z' }),
      sub({ actor: 'live', subscribed_at: '2026-10-29T00:00:00Z' }),
    ])
    expect(rows.map((row) => row.actor)).toEqual(['live', 'cancel', 'old'])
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
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
  })
})
