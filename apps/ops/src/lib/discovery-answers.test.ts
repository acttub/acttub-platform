import { describe, expect, it } from 'vitest'
import { DISCOVERY_SKIPPED, deriveDiscoveryAnswers } from './discovery-answers'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-20T12:00:00+09:00').getTime()
const row = (actor: string, device: string, discovery: Record<string, unknown> | null, signupAt = '2026-10-15T01:00:00.000000Z') => ({
  actor,
  signup_at: signupAt,
  platform: device === '기록 없음' ? '웹' : '앱',
  device,
  first_upload_at: null,
  ...(discovery ?? {}),
})
const core = {
  signup_rows: [
    row('배우 i1', 'iOS 앱', { discovery_answered: true, discovery_source: 'instagram', discovery_detail: 'ad' }),
    row('배우 i2', 'iOS 앱', { discovery_answered: true, discovery_source: 'instagram', discovery_detail: 'other_post' }),
    row('배우 i3', 'iOS 앱', { discovery_answered: true, discovery_source: 'friend', discovery_detail: null }),
    row('배우 a1', '안드로이드 앱', { discovery_answered: true, discovery_source: null, discovery_detail: null }),
    row('배우 a2', '안드로이드 앱', { discovery_answered: false, discovery_source: null, discovery_detail: null }),
    row('배우 a3', '안드로이드 앱', { discovery_answered: true, discovery_source: 'other', discovery_detail: null }),
    // 웹 가입은 질문을 받지 않으므로 세지 않는다
    row('배우 w1', '기록 없음', { discovery_answered: false, discovery_source: null, discovery_detail: null }),
    // 30일 밖
    row('배우 old', 'iOS 앱', { discovery_answered: true, discovery_source: 'friend', discovery_detail: null }, '2026-08-01T01:00:00.000000Z'),
  ],
  signup_attributions: [
    { actor: '배우 i1', source: 'airbridge', channel: 'facebook.business', campaign: '릴스 통합' },
    { actor: '배우 i2', source: 'airbridge', channel: 'unattributed', campaign: null },
    { actor: '배우 a3', source: 'airbridge', channel: 'unattributed', campaign: null },
  ],
}

describe('deriveDiscoveryAnswers', () => {
  it('같은 기간 앱 가입만 세고 답·건너뜀·안 받음을 가른다', () => {
    const view = deriveDiscoveryAnswers(core, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.appSignups).toBe(6)
    expect(view.answered).toBe(4)
    expect(view.skipped).toBe(1)
    expect(view.notAsked).toBe(1)
  })

  it('답마다 Airbridge 쪽 결과를 나란히 센다', () => {
    const view = deriveDiscoveryAnswers(core, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.bySource.map((r) => [r.key, r.answers, r.identified, r.unattributed, r.missing])).toEqual([
      ['instagram', 2, 1, 1, 0],
      ['friend', 1, 0, 0, 1],
      ['other', 1, 0, 1, 0],
      [DISCOVERY_SKIPPED, 1, 0, 0, 1],
    ])
    expect(view.bySource[0].identifiedChannels).toEqual([{ channel: 'facebook.business', count: 1 }])
    expect(view.instagramDetails).toEqual([
      { key: 'ad', label: '광고로', count: 1 },
      { key: 'other_post', label: '다른 사람 게시물', count: 1 },
    ])
  })

  it('전체 기간이면 30일 밖 가입도 든다', () => {
    const view = deriveDiscoveryAnswers(core, { asOfMs: AS_OF, period: 'all' })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.appSignups).toBe(7)
    expect(view.bySource.find((r) => r.key === 'friend')?.answers).toBe(2)
  })

  it('서버가 칸을 주지 않으면 0명으로 바꾸지 않고 배포 전으로 알린다', () => {
    const old = { signup_rows: [{ actor: '배우 x', signup_at: '2026-10-15T01:00:00.000000Z', platform: '앱', device: 'iOS 앱' }] }
    const view = deriveDiscoveryAnswers(old, { asOfMs: AS_OF, period: 30 })
    expect(view.status).toBe('pending')
    if (view.status === 'pending') expect(view.appSignups).toBe(1)
    expect(deriveDiscoveryAnswers({}, { asOfMs: AS_OF }).status).toBe('unavailable')
  })
})
