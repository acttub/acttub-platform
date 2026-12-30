import { describe, expect, it } from 'vitest'
import { deriveNaverAds, naverStatusLabel } from './naver-ads'

describe('deriveNaverAds', () => {
  it('구역이 없으면 미연결로 그린다', () => {
    const view = deriveNaverAds(undefined)
    expect(view.ok).toBe(false)
    expect(view.error).toBe('수집기가 아직 이 구역을 보내지 않는다')
    expect(view.keywords).toEqual([])
  })

  it('수집 실패 사유를 그대로 보인다', () => {
    const view = deriveNaverAds({ ok: false, error: '네이버 검색광고 키 없음 — NAVER_SA_SECRET_KEY', data: null })
    expect(view.ok).toBe(false)
    expect(view.error).toContain('키 없음')
  })

  it('수집기 스키마를 읽고 빠진 필드는 null 로 둔다', () => {
    const view = deriveNaverAds({
      ok: true,
      error: null,
      data: {
        fetched_at: '2026-10-07T14:18:21+09:00',
        bizmoney: 50000,
        window: { since: '2026-09-08', until: '2026-10-07' },
        totals: { impressions: 40, clicks: 2, cost: 240, ctr: 5, cpc: 120 },
        totals_today: { impressions: 0, clicks: 0, cost: 0, ctr: null, cpc: null },
        campaigns: [{ id: 'cmp-1', name: '네이버검색', status: 'ELIGIBLE', status_reason: 'ELIGIBLE', daily_budget: 3600, period_start: '2026-10-07', period_end: '2026-10-12', window: { impressions: 40 } }],
        keywords: [{ id: 'kw-1', keyword: '연기', status: 'PAUSED', status_reason: 'KEYWORD_UNDER_REVIEW', bid: 100, window: { impressions: 30, clicks: 2, cost: 240, avg_rank: 3.2 } }],
        ads: [{ id: 'ad-1', headline: '혼자 하는 연기 연습', landing_url: 'https://acttub.com/app' }],
        daily: [{ date: '2026-10-07', impressions: 40, clicks: 2, cost: 240 }, { impressions: 1 }],
      },
    })
    expect(view.ok).toBe(true)
    expect(view.bizmoney).toBe(50000)
    expect(view.totals.cpc).toBe(120)
    expect(view.totals_today.ctr).toBeNull()
    expect(view.campaigns[0].window.clicks).toBeNull()
    expect(view.keywords[0].window.avg_rank).toBe(3.2)
    expect(view.ads[0].description).toBe('')
    expect(view.daily).toHaveLength(1)
  })

  it('상태 코드를 한국어로 바꾸고 모르는 코드는 그대로 둔다', () => {
    expect(naverStatusLabel('PAUSED', 'BUSINESS_CHANNEL_UNDER_REVIEW')).toBe('비즈채널 검토중')
    expect(naverStatusLabel('ELIGIBLE', null)).toBe('노출 가능')
    expect(naverStatusLabel('PAUSED', 'SOMETHING_NEW')).toBe('SOMETHING_NEW')
  })
})
