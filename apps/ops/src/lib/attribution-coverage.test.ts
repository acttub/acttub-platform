import { describe, expect, it } from 'vitest'
import { ATTRIBUTION_MIN_APP_VERSION, addCoverage, classifyCoverage, emptyCoverage, parseAppClient, recordedViaOf } from './attribution-coverage'
import { deriveGrowthFunnel } from './growth-funnel'
import { renderGrowthBody } from './growth-mentoring-view'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-15T12:00:00+09:00').getTime()
const profile = { experience: 'y1_to_3', goal: 'audition', directions: ['media'] }
const noProfile = { experience: null, goal: null, directions: [] }
const row = (actor: string, extra: Record<string, unknown>) => ({ actor, signup_at: '2026-10-14T01:00:00.000000Z', platform: '앱', device: 'iOS 앱', first_upload_at: null, ...extra })

describe('classifyCoverage', () => {
  it('앱 가입을 기록·미완료·조회 중·옛 앱·진짜 누락으로 가른다', () => {
    const app = true
    expect(classifyCoverage(row('a', profile), { channel: 'x' }, app).bucket).toBe('recorded')
    expect(classifyCoverage(row('b', noProfile), undefined, app).bucket).toBe('incomplete')
    expect(classifyCoverage(row('c', { ...profile, airbridge_lookup_pending: true }), undefined, app).bucket).toBe('pending')
    expect(classifyCoverage(row('d', { ...profile, signup_client: 'app/0.1.2' }), undefined, app)).toMatchObject({ bucket: 'old_app', estimated: false })
    expect(classifyCoverage(row('e', { ...profile, signup_client: 'app/0.1.3' }), undefined, app).bucket).toBe('missing')
    expect(classifyCoverage(row('f', { ...profile, signup_client: 'app/0.2.0' }), undefined, app).bucket).toBe('missing')
    expect(classifyCoverage(row('g', { ...profile, signup_client: 'app/0.1.10' }), undefined, app).bucket).toBe('missing')
  })

  it('signup_client 가 없으면 discovery_answered=false 를 옛 앱 추정으로 쓴다', () => {
    expect(classifyCoverage(row('a', { ...profile, discovery_answered: false }), undefined, true)).toMatchObject({ bucket: 'old_app', estimated: true })
    expect(classifyCoverage(row('b', { ...profile, discovery_answered: true }), undefined, true).bucket).toBe('missing')
    // 판 기록이 있으면 질문 여부보다 판이 우선이다.
    expect(classifyCoverage(row('c', { ...profile, signup_client: 'app/0.1.5', discovery_answered: false }), undefined, true).bucket).toBe('missing')
  })

  it('옛 서버 스냅샷처럼 새 필드가 모두 없으면 미완료·옛 앱으로 단정하지 않고 종전처럼 누락이다', () => {
    expect(classifyCoverage({ actor: 'x' }, undefined, true).bucket).toBe('missing')
  })

  it('웹 가입은 진짜 누락에 넣지 않는다', () => {
    expect(classifyCoverage(row('w', { platform: '웹', ...noProfile }), undefined, false).bucket).toBe('web_unrecorded')
  })

  it('recorded_via 가 없으면 app(웹 UTM 은 web)으로 본다', () => {
    expect(recordedViaOf({ source: 'airbridge' })).toBe('app')
    expect(recordedViaOf({ source: 'web_utm' })).toBe('web')
    expect(recordedViaOf({ source: 'airbridge', recorded_via: 'server' })).toBe('server')
  })

  it('앱 판 헤더만 읽고 기준 판은 0.1.3 이다', () => {
    expect(parseAppClient('app/0.1.4')).toEqual([0, 1, 4])
    expect(parseAppClient('web/0.1.0')).toBeNull()
    expect(parseAppClient(null)).toBeNull()
    expect(ATTRIBUTION_MIN_APP_VERSION).toBe('0.1.3')
  })

  it('가입 미완료만 분모에서 빠진다', () => {
    const cov = emptyCoverage()
    addCoverage(cov, classifyCoverage(row('a', noProfile), undefined, true), false)
    addCoverage(cov, classifyCoverage(row('b', profile), { channel: 'unattributed' }, true), false)
    expect(cov).toMatchObject({ incomplete: 1, recorded: 1, unattributed: 1, denominator: 1 })
  })
})

describe('deriveGrowthFunnel 커버리지', () => {
  const core = {
    signup_rows: [
      row('배우 s1', { ...profile, signup_client: 'app/0.1.4' }),                                  // 앱이 채움(식별)
      row('배우 s2', { ...profile, signup_client: 'app/0.1.4' }),                                  // 서버가 채움(미귀속)
      row('배우 s3', { ...profile, signup_client: 'app/0.1.4', airbridge_lookup_pending: true }),   // 조회 중
      row('배우 s4', { ...profile, signup_client: 'app/0.1.4' }),                                  // 진짜 누락
      row('배우 s5', { ...noProfile, signup_client: 'app/0.1.4' }),                                // 미완료
      row('배우 s6', { ...profile, signup_client: 'app/0.1.2' }),                                  // 옛 앱
      row('배우 s7', { ...profile, discovery_answered: false, signup_at: '2026-10-13T01:00:00.000000Z' }), // 옛 앱 추정, 다른 날
      row('배우 w1', { platform: '웹', device: '기록 없음', ...noProfile }),                        // 웹 기록 없음
    ],
    activity_rows: [],
    signup_attributions: [
      { actor: '배우 s1', channel: 'facebook.business', source: 'airbridge', recorded_via: 'app' },
      { actor: '배우 s2', channel: 'unattributed', source: 'airbridge', recorded_via: 'server' },
    ],
  }

  it('원인별로 센다', () => {
    const view = deriveGrowthFunnel(core, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready')
    expect(view.coverage).toMatchObject({
      recorded: 2, identified: 1, unattributed: 1, incomplete: 1, pending: 1, oldApp: 2, oldAppEstimated: 1, missing: 1, webUnrecorded: 1, denominator: 7,
    })
    expect(view.coverage.recordedVia.app).toEqual({ identified: 1, unattributed: 0 })
    expect(view.coverage.recordedVia.server).toEqual({ identified: 0, unattributed: 1 })
    expect(view.missingByDay).toEqual([{ date: '2026-10-14', newApp: 4, pending: 1, missing: 1 }])
  })

  it('새 필드가 없는 옛 스냅샷도 그린다', () => {
    const old = { ...core, signup_rows: core.signup_rows.map(({ actor, signup_at, platform, device, first_upload_at }) => ({ actor, signup_at, platform, device, first_upload_at })) }
    const view = deriveGrowthFunnel(old, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready')
    expect(view.coverage).toMatchObject({ recorded: 2, incomplete: 0, oldApp: 0, pending: 0, missing: 5, webUnrecorded: 1 })
  })
})

describe('renderGrowthBody 커버리지 문구', () => {
  it('식별·미귀속 하위 구분과 진짜 누락 숫자를 보인다', async () => {
    const { deriveMentoringReport } = await import('./growth-mentoring')
    const report = deriveMentoringReport(
      { signup_rows: [row('배우 s1', { ...profile, signup_client: 'app/0.1.4' }), row('배우 s4', { ...profile, signup_client: 'app/0.1.4' })], activity_rows: [], signup_attributions: [{ actor: '배우 s1', channel: 'unattributed', source: 'airbridge', recorded_via: 'server' }] },
      { from: '2026-10-01', to: '2026-10-15', asOfMs: AS_OF },
    )
    const html = renderGrowthBody(report, { status: 'unavailable', reason: 'test' } as never)
    expect(html).toContain('진짜 누락 1명')
    expect(html).toContain('서버가 채움 1')
  })
})
