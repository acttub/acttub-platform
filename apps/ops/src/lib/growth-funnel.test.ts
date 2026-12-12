import { describe, expect, it } from 'vitest'
import { SOURCE_UNATTRIBUTED, SOURCE_UNKNOWN, deriveGrowthFunnel, growthPlatform, parseGrowthPeriod } from './growth-funnel'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-10T12:00:00+09:00').getTime()
const core = {
  signup_rows: [
    // iOS · 메타 광고 · 코칭 업로드 → 대화 마무리 → 다른 날 리딩
    { actor: '배우 i1', signup_at: '2026-10-08T01:00:00.000000Z', platform: '앱', device: 'iOS 앱', first_upload_at: '2026-10-08T02:00:00.000000Z' },
    // iOS · 기록 없음 · 가입만
    { actor: '배우 i2', signup_at: '2026-10-09T01:00:00.000000Z', platform: '앱', device: 'iOS 앱', first_upload_at: null },
    // Android · 광고 아님 · 리딩 완료 1회
    { actor: '배우 a1', signup_at: '2026-10-07T01:00:00.000000Z', platform: '앱', device: '안드로이드 앱', first_upload_at: null },
    // 웹 · 업로드만 하고 연습 세션 없음
    { actor: '배우 w1', signup_at: '2026-10-06T01:00:00.000000Z', platform: '웹', device: '기록 없음', first_upload_at: '2026-10-06T03:00:00.000000Z' },
    // 30일 밖 가입 — 30일 기간에서는 빠지고 전체 기간에만 든다
    { actor: '배우 old', signup_at: '2026-08-01T01:00:00.000000Z', platform: '앱', device: '안드로이드 앱', first_upload_at: null },
  ],
  activity_rows: [
    { activity_id: 'coaching:p1', actor: '배우 i1', feature: 'coaching', status: 'analyzed', created_at: '2026-10-08T02:10:00Z' },
    { activity_id: 'reading:r1', actor: '배우 i1', feature: 'reading', status: 'in_progress', created_at: '2026-10-09T02:10:00Z' },
    { activity_id: 'reading:r2', actor: '배우 a1', feature: 'reading', status: 'completed', created_at: '2026-10-07T02:10:00Z' },
    { activity_id: 'challenge:c1', actor: '배우 old', feature: 'challenge', status: 'visible', created_at: '2026-08-02T02:10:00Z' },
  ],
  sessions: [{ practice_session_id: 'p1', coach_status: 'closed' }],
  signup_attributions: [
    { actor: '배우 i1', channel: 'facebook.business', campaign: 'ACTTUB | iOS 앱 설치 릴스' },
    { actor: '배우 a1', channel: 'unattributed', campaign: null },
  ],
}

describe('deriveGrowthFunnel', () => {
  it('같은 기간 가입 코호트를 플랫폼별로 단계마다 센다', () => {
    const view = deriveGrowthFunnel(core, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.since).toBe('2026-09-11')
    expect(view.total.counts).toEqual({ signup: 4, started: 2, uploaded: 2, completed: 2, repeated: 1, returned: 1 })
    expect(view.byPlatform.map((row) => [row.key, row.counts])).toEqual([
      ['iOS', { signup: 2, started: 1, uploaded: 1, completed: 1, repeated: 1, returned: 1 }],
      ['Android', { signup: 1, started: 1, uploaded: 0, completed: 1, repeated: 0, returned: 0 }],
      ['웹', { signup: 1, started: 0, uploaded: 1, completed: 0, repeated: 0, returned: 0 }],
    ])
  })

  it('유입 소스는 Airbridge 채널 · 광고 아님 · 기록 없음으로 나눈다', () => {
    const view = deriveGrowthFunnel(core, { asOfMs: AS_OF, period: 30 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.bySource.map((row) => [row.key, row.counts.signup, row.counts.completed])).toEqual([
      ['facebook.business', 1, 1],
      [SOURCE_UNATTRIBUTED, 1, 1],
      [SOURCE_UNKNOWN, 2, 0],
    ])
    expect(view.bySourcePlatform.map((row) => [row.source, row.platform, row.counts.signup])).toEqual([
      ['facebook.business', 'iOS', 1],
      [SOURCE_UNATTRIBUTED, 'Android', 1],
      [SOURCE_UNKNOWN, 'iOS', 1],
      [SOURCE_UNKNOWN, '웹', 1],
    ])
  })

  it('전체 기간은 오래된 가입도 넣고, 챌린지 참여작은 업로드·완료로 센다', () => {
    const view = deriveGrowthFunnel(core, { asOfMs: AS_OF, period: 'all' })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.since).toBeNull()
    expect(view.byPlatform[1].counts).toEqual({ signup: 2, started: 2, uploaded: 1, completed: 2, repeated: 0, returned: 0 })
  })

  it('코치 대화가 열려 있으면 완료로 세지 않는다', () => {
    const view = deriveGrowthFunnel({ ...core, sessions: [{ practice_session_id: 'p1', coach_status: 'open' }] }, { asOfMs: AS_OF, period: 7 })
    if (view.status !== 'ready') throw new Error('ready 여야 한다')
    expect(view.byPlatform[0].counts.completed).toBe(0)
  })

  it('signup_rows 가 없으면 0명으로 바꾸지 않고 unavailable 로 둔다', () => {
    expect(deriveGrowthFunnel({ activity_rows: [] })).toMatchObject({ status: 'unavailable' })
    expect(deriveGrowthFunnel(null)).toMatchObject({ status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다' })
  })

  it('기간 파라미터와 기기 분류', () => {
    expect(parseGrowthPeriod('7')).toBe(7)
    expect(parseGrowthPeriod('all')).toBe('all')
    expect(parseGrowthPeriod('99')).toBe(30)
    expect(parseGrowthPeriod(null)).toBe(30)
    expect(growthPlatform('iOS 앱', '앱')).toBe('iOS')
    expect(growthPlatform('안드로이드 앱', '앱')).toBe('Android')
    expect(growthPlatform('아이폰', '웹')).toBe('웹')
  })
})


it('웹 UTM과 앱 귀속을 구분하고 같은 가입 기간의 캠페인·기록률을 센다', () => {
  const view = deriveGrowthFunnel({...core, signup_attributions:[...core.signup_attributions, {actor:'배우 w1', source:'web_utm', channel:'filmmakers', medium:'community', campaign:'202610'}]}, {asOfMs:AS_OF,period:7})
  if(view.status !== 'ready') throw new Error('ready')
  expect(view.coverage).toMatchObject({recorded:3,identified:2,unattributed:1,missing:1,webUnrecorded:0,denominator:4})
  expect(view.byCampaignPlatform.find(row=>row.platform==='웹')).toMatchObject({source:'웹 UTM · filmmakers / community',campaign:'202610',counts:{signup:1,uploaded:1}})
  expect(view.byCampaignPlatform.reduce((n,row)=>n+row.counts.signup,0)).toBe(4)
})

it('출처 배열 누락은 수집 필드 없음으로, 빈 배열은 실제 미기록으로 구분한다', () => {
  const missing=deriveGrowthFunnel({...core,signup_attributions:undefined},{asOfMs:AS_OF})
  const empty=deriveGrowthFunnel({...core,signup_attributions:[]},{asOfMs:AS_OF})
  expect(missing).toMatchObject({status:'ready',attributionAvailable:false})
  expect(empty).toMatchObject({status:'ready',attributionAvailable:true,coverage:{recorded:0,missing:3,webUnrecorded:1}})
})

it('중복 가입행·미래 활동·가입 전 활동을 이번 가입 성과에 넣지 않는다',()=>{
  const view=deriveGrowthFunnel({...core,signup_rows:[...core.signup_rows,core.signup_rows[0]],activity_rows:[...core.activity_rows, {actor:'배우 i2',feature:'reading',status:'completed',created_at:'2026-10-08T12:00:00Z'}, {actor:'배우 i2',feature:'reading',status:'completed',created_at:'2026-10-11T12:00:00Z'}]},{asOfMs:AS_OF})
  expect(view).toMatchObject({status:'ready',total:{counts:{signup:4,started:2,completed:2}}})
})
