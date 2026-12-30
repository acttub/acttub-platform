import { describe, expect, it } from 'vitest'
import { deriveAdsPerformance } from './ads-performance'
import { deriveAiUsage } from './ai-usage'
import type { Snapshot } from './ops-data'

const snapshot = (sections: Record<string, any>): Snapshot => ({
  generated_at: '2026-09-26T00:18:30+09:00',
  collector_version: 'test',
  sections: Object.fromEntries(Object.entries(sections).map(([name, data]) => [name, { ok: true, error: null, data }])),
})

describe('deriveAdsPerformance', () => {
  it('광고 ID 로 GA4 유입을 잇고, 이어지지 않은 광고의 7일 지출을 따로 센다', () => {
    const view = deriveAdsPerformance(snapshot({
      ads: {
        totals: { link_clicks: 5, impressions: 200 },
        basis: { window_7d: { date_start: '2026-09-19', date_stop: '2026-09-25' } },
        ads: [{ ad_id: 101, spend_7d: 1000 }, { ad_id: 202, spend_7d: 300, landing_page_views_7d: 0, link_clicks_7d: '4' }, { ad_id: null, spend_7d: 20 }],
      },
      funnel: { contents: [
        { content: '101', host: 'acttub.com', seven_days_sessions: 3 },
        { content: 101, host: 'mono.acttub.com', seven_days_sessions: 2 },
      ] },
    }))
    expect(view.adRows.map(({ matched, coreSessions, subSessions }) => [matched, coreSessions, subSessions])).toEqual([[true, 3, 2], [false, null, null], [false, null, null]])
    expect(view).toMatchObject({ averageLinkCtr: 2.5, trackedAdsCount: 1, untrackedSpend7d: 320, hasProfileLandingZero7d: true })
  })

  it('광고 구역이 없거나 7일 창이 실패하면 0이 아니라 모르는 값으로 둔다', () => {
    expect(deriveAdsPerformance(snapshot({}))).toMatchObject({ adRows: [], averageLinkCtr: null, untrackedSpend7d: null, hasProfileLandingZero7d: false })
    expect(deriveAdsPerformance(snapshot({ ads: { basis: { window_7d: { error: '한도 초과' } }, ads: [{ ad_id: 1, spend_7d: 5 }] } })))
      .toMatchObject({ window7dError: '한도 초과', window7dAvailable: false, untrackedSpend7d: null })
  })
})

describe('deriveAiUsage', () => {
  it('값을 매긴 행이 없으면 0원이 아니라 —, 단가를 모르는 모델이 섞이면 + 를 붙인다', () => {
    expect(deriveAiUsage(snapshot({}))).toMatchObject({ rows: [], cost24: '—', cost7d: '—' })
    const unknown = { model: '모르는 모델', h24: 10, d7: 10 }
    expect(deriveAiUsage(snapshot({ ai_usage: { series: [unknown, null] } }))).toMatchObject({ rows: [unknown], unpriced: [unknown], cost24: '—' })
  })
})
