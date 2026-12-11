import { describe, expect, it } from 'vitest'
import { deriveSignupAttributions } from './signup-attribution'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-03T12:00:00+09:00').getTime()
const core = {
  signup_attributions: [
    { actor: '배우 aaaa1111', signup_at: '2026-10-01T03:00:00.000000Z', platform: 'ios', channel: 'facebook.business',
      campaign: 'ACTTUB | iOS 앱 설치 릴스', ad_group: 'iOS 앱 설치 | 연기', ad_creative: '대사분석 릴스' },
    { actor: '배우 bbbb2222', signup_at: '2026-10-01T02:00:00.000000Z', platform: 'ios', channel: 'facebook.business',
      campaign: 'ACTTUB | iOS 앱 설치 릴스', ad_group: 'iOS 앱 설치 | 연기', ad_creative: '대사분석 릴스' },
    { actor: '배우 cccc3333', signup_at: '2026-10-01T01:00:00.000000Z', platform: 'android', channel: 'unattributed',
      campaign: null, ad_group: null, ad_creative: null },
    { actor: '배우 dddd4444', signup_at: '2026-10-02T01:00:00.000000Z', platform: 'android', channel: 'filmmakers',
      campaign: '202610_coach', ad_group: null, ad_creative: null },
    { actor: '', channel: 'facebook.business' },
  ],
  activity_rows: [
    { activity_id: 'reading:r1', actor: '배우 aaaa1111', feature: 'reading', status: 'completed', created_at: '2026-10-01T04:00:00Z' },
    { activity_id: 'reading:r2', actor: '배우 aaaa1111', feature: 'reading', status: 'stopped', created_at: '2026-10-01T05:00:00Z' },
    { activity_id: 'coaching:p1', actor: '배우 aaaa1111', feature: 'coaching', status: 'analyzed', created_at: '2026-10-02T05:00:00Z' },
    { activity_id: 'reading:r3', actor: '배우 cccc3333', feature: 'reading', status: 'in_progress', created_at: '2026-10-01T02:00:00Z' },
    { activity_id: 'coaching:p2', actor: '배우 dddd4444', feature: 'coaching', status: 'analyzed', created_at: '2026-10-02T02:00:00Z' },
  ],
  // 코칭 완료는 activity_rows.status(analyzed)가 아니라 코치 대화가 닫혔는지로 본다.
  sessions: [
    { practice_session_id: 'p1', coach_status: 'closed' },
    { practice_session_id: 'p2', coach_status: 'closed' },
  ],
}

describe('deriveSignupAttributions', () => {
  it('가명으로 활동 원장과 이어 광고별 가입과 실제 이용을 센다', () => {
    const view = deriveSignupAttributions(core, { asOfMs: AS_OF })
    expect(view.status).toBe('ready')
    expect(view.total).toBe(4)
    expect(view.attributed).toBe(3)
    expect(view.rows[0]).toMatchObject({
      actor: '배우 aaaa1111',
      activities: 3,
      completed: 2,
      activeDays: 2,
      features: ['coaching', 'reading'],
      featureCounts: { coaching: 1, reading: 2, challenge: 0 },
      firstActivityAt: '2026-10-01T04:00:00Z',
      lastActivityAt: '2026-10-02T05:00:00Z',
      stage: 'returned',
    })
    expect(view.rows[1]).toMatchObject({ actor: '배우 bbbb2222', activities: 0, features: [], stage: 'signup' })
    expect(view.rows[2]).toMatchObject({ actor: '배우 cccc3333', activities: 1, completed: 0, stage: 'started' })
    expect(view.rows[3]).toMatchObject({ actor: '배우 dddd4444', completed: 1, activeDays: 1, stage: 'completed' })
  })

  it('캠페인별로 가입·시작·완료·재방문과 기능별 사람 수를 센다', () => {
    const view = deriveSignupAttributions(core, { asOfMs: AS_OF })
    expect(view.campaigns.map(({ key, ...rest }) => rest)).toEqual([
      {
        source: 'airbridge', medium: null, channel: 'facebook.business', campaign: 'ACTTUB | iOS 앱 설치 릴스', signups: 2, used: 1, completed: 1, returned: 1,
        featureUsers: { coaching: 1, reading: 1, challenge: 0 }, activities: 3, lastActivityAt: '2026-10-02T05:00:00Z',
      },
      {
        source: 'airbridge', medium: null, channel: 'filmmakers', campaign: '202610_coach', signups: 1, used: 1, completed: 1, returned: 0,
        featureUsers: { coaching: 1, reading: 0, challenge: 0 }, activities: 1, lastActivityAt: '2026-10-02T02:00:00Z',
      },
      {
        source: 'airbridge', medium: null, channel: 'unattributed', campaign: null, signups: 1, used: 1, completed: 0, returned: 0,
        featureUsers: { coaching: 0, reading: 1, challenge: 0 }, activities: 1, lastActivityAt: '2026-10-01T02:00:00Z',
      },
    ])
  })

  it('최근 N일 캠페인별 일별 가입과 활동한 사람을 KST 날짜로 센다', () => {
    const view = deriveSignupAttributions(core, { asOfMs: AS_OF, trendDays: 3 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.trend.days).toEqual(['2026-10-01', '2026-10-02', '2026-10-03'])
    expect(view.trend.series[0]).toMatchObject({ campaign: 'ACTTUB | iOS 앱 설치 릴스', signups: [2, 0, 0], active: [1, 1, 0] })
    expect(view.trend.series[1]).toMatchObject({ campaign: '202610_coach', signups: [0, 1, 0], active: [0, 1, 0] })
  })

  it('코치 대화가 열려 있으면 analyzed 여도 완료가 아니다', () => {
    const open = deriveSignupAttributions(
      { ...core, sessions: [{ practice_session_id: 'p1', coach_status: 'open' }] },
      { asOfMs: AS_OF },
    )
    expect(open.rows[0]).toMatchObject({ actor: '배우 aaaa1111', completed: 1 })
    expect(open.rows[3]).toMatchObject({ actor: '배우 dddd4444', completed: 0, stage: 'started' })
  })

  it('필드가 없으면 0건으로 바꾸지 않고 unavailable 로 둔다', () => {
    expect(deriveSignupAttributions({ activity_rows: [] }).status).toBe('unavailable')
    expect(deriveSignupAttributions(null)).toMatchObject({ status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다', trend: null })
  })

  it('빈 목록은 ready 이고 0건이다', () => {
    expect(deriveSignupAttributions({ signup_attributions: [], activity_rows: [] }, { asOfMs: AS_OF })).toMatchObject({
      status: 'ready',
      total: 0,
      rows: [],
      campaigns: [],
      trend: { series: [] },
    })
  })
})


it('같은 캠페인명도 웹 UTM·Airbridge와 서로 다른 매체를 합치지 않는다', () => {
  const view = deriveSignupAttributions({ signup_attributions: [
    { actor: 'a', source: 'airbridge', channel: 'facebook.business', campaign: 'test' },
    { actor: 'b', source: 'web_utm', medium: 'social', channel: 'facebook.business', campaign: 'test' },
    { actor: 'c', source: 'web_utm', medium: 'community', channel: 'facebook.business', campaign: 'test' },
  ], activity_rows: [] }, {asOfMs: AS_OF})
  expect(view.campaigns).toHaveLength(3)
  expect(view.attributed).toBe(3)
})

it('Meta 측정 채널만 개인 표에서 광고 이름을 가린다', async () => {
  const { isMetaMeasuredChannel } = await import('./signup-attribution')
  expect(isMetaMeasuredChannel('airbridge', 'facebook.business')).toBe(true)
  expect(isMetaMeasuredChannel('airbridge', 'restricted')).toBe(true)
  expect(isMetaMeasuredChannel('airbridge', 'unattributed')).toBe(false)
  expect(isMetaMeasuredChannel('airbridge', 'filmmakers')).toBe(false)
  expect(isMetaMeasuredChannel('web_utm', 'instagram')).toBe(false)
})
