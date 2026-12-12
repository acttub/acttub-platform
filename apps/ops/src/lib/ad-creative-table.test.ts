import { describe, expect, it } from 'vitest'
import { deriveAdCreativeTable } from './ad-creative-table'
import { deriveSignupAttributions } from './signup-attribution'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-06T12:00:00+09:00').getTime()
const CAMPAIGN = 'ACTTUB | Android 앱 설치 릴스 | 20261004'
const ads = {
  ads: [
    { ad_id: '1', campaign_name: CAMPAIGN, ad_name: '대사분석 릴스 | Android 앱 설치', effective_status: 'ACTIVE', spend: 7000, spend_7d: 6000, app_installs: 10, app_installs_since_attribution: 4, start_time: '2026-10-04T10:00:00+0900' },
    { ad_id: '2', campaign_name: CAMPAIGN, ad_name: '샤갈 대사암기 릴스 | Android 앱 설치', effective_status: 'ACTIVE', spend: 3000, spend_7d: 900, app_installs: 6 },
    { ad_id: '3', campaign_name: 'Instagram 게시물: 자문단\n모집', ad_name: 'Instagram 게시물: 자문단\n모집', effective_status: 'PAUSED', spend: 400, spend_7d: 0, app_installs: 0 },
    { ad_id: '4', campaign_name: 'Instagram 게시물: 자문단 모집', ad_name: 'Instagram 게시물: 자문단 모집', effective_status: 'ACTIVE', spend: 100, spend_7d: 0, app_installs: 0 },
  ],
}
const core = {
  signup_attributions: [
    { actor: '배우 a', source: 'airbridge', channel: 'facebook.business', campaign: CAMPAIGN, ad_group: 'Android 앱 설치 | 연기', ad_creative: '대사분석 릴스 | Android 앱 설치' },
    { actor: '배우 b', source: 'airbridge', channel: 'facebook.business', campaign: CAMPAIGN, ad_group: 'Android 앱 설치 | 연기', ad_creative: '대사분석 릴스 | Android 앱 설치' },
    { actor: '배우 c', source: 'airbridge', channel: 'restricted', campaign: CAMPAIGN, ad_group: null, ad_creative: null },
    { actor: '배우 d', source: 'airbridge', channel: 'unattributed', campaign: null, ad_group: null, ad_creative: null },
  ],
  activity_rows: [
    { activity_id: 'reading:r1', actor: '배우 a', feature: 'reading', status: 'completed', created_at: '2026-10-04T04:00:00Z' },
    { activity_id: 'reading:r2', actor: '배우 a', feature: 'reading', status: 'completed', created_at: '2026-10-05T04:00:00Z' },
    { activity_id: 'reading:r3', actor: '배우 c', feature: 'reading', status: 'in_progress', created_at: '2026-10-05T05:00:00Z' },
  ],
}

describe('deriveAdCreativeTable', () => {
  it('같은 캠페인 안 광고를 나누고 이름이 맞는 가입을 Meta 광고 줄에 붙인다', () => {
    const table = deriveAdCreativeTable(ads, deriveSignupAttributions(core, { asOfMs: AS_OF }))
    expect(table.attributionReady).toBe(true)
    const [first, second] = table.current
    expect(first).toMatchObject({
      creative: '대사분석 릴스 | Android 앱 설치',
      adGroups: ['Android 앱 설치 | 연기'],
      meta: { adCount: 1, spend: 7000, spend7d: 6000, installs: 10, installsSinceAttribution: 4 },
      signups: 2, used: 1, completed: 1, returned: 1,
      featureUsers: { coaching: 0, reading: 1, challenge: 0 },
    })
    expect(second).toMatchObject({ creative: '샤갈 대사암기 릴스 | Android 앱 설치', signups: 0, meta: { spend7d: 900 } })
  })

  it('소재 이름 없는 가입과 미귀속은 따로 남기고 버리지 않는다', () => {
    const table = deriveAdCreativeTable(ads, deriveSignupAttributions(core, { asOfMs: AS_OF }))
    const orphans = table.current.filter((row) => !row.meta)
    expect(orphans).toHaveLength(2)
    expect(orphans.find((row) => row.channel === 'restricted')).toMatchObject({ campaign: CAMPAIGN, creative: null, signups: 1, used: 1 })
    expect(orphans.find((row) => row.channel === 'unattributed')).toMatchObject({ campaign: null, signups: 1, used: 0 })
    const total = [...table.current, ...table.past].reduce((sum, row) => sum + (row.signups ?? 0), 0)
    expect(total).toBe(4)
  })

  it('이름 공백·게시물 접두어가 달라도 같은 광고면 한 줄로 합치고 지난 광고로 보낸다', () => {
    const table = deriveAdCreativeTable(ads, deriveSignupAttributions(core, { asOfMs: AS_OF }))
    expect(table.past).toHaveLength(1)
    expect(table.past[0]).toMatchObject({ creative: '자문단 모집', meta: { adCount: 2, spend: 500, spend7d: 0, statuses: ['PAUSED', 'ACTIVE'] } })
  })

  it('귀속 데이터를 못 읽으면 가입 칸은 0이 아니라 미확인(null)이다', () => {
    const table = deriveAdCreativeTable(ads, deriveSignupAttributions({ activity_rows: [] }))
    expect(table.attributionReady).toBe(false)
    expect(table.current[0]).toMatchObject({ signups: null, used: null, featureUsers: null, meta: { spend7d: 6000 } })
  })

  it('광고 목록이 없어도 귀속 가입만으로 줄을 만든다', () => {
    const table = deriveAdCreativeTable(null, deriveSignupAttributions(core, { asOfMs: AS_OF }))
    expect(table.current.reduce((sum, row) => sum + (row.signups ?? 0), 0)).toBe(4)
    expect(table.current.every((row) => row.meta === null)).toBe(true)
  })
})
