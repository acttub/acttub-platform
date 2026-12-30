import { describe, expect, it } from 'vitest'
import { endOfKstDay, type AppAd } from './app-ads'
import { endingSoon, filterByStatus, isLive, liveSummary, sortAds, sumDay, thumbOf, yesterdayKst } from './app-ads-view'

const base: AppAd = {
  id: '00112233-4455-6677-8899-aabbccddeeff', kind: 'direct', status: 'active', slots: [], audience: 'all', priority: 0,
  advertiser_name: '학원', headline: null, body: null, image_large_banner: null, image_banner: null, image_medium_rectangle: null,
  image_large_banner_url: null, image_banner_url: null, image_medium_rectangle_url: null, link_url: 'https://e.com', app_path: null,
  starts_at: null, ends_at: null, created_at: '2026-10-01T00:00:00+09:00', updated_at: '', impressions: 0, clicks: 0, share_percent: 100,
}
const ad = (patch: Partial<AppAd>): AppAd => ({ ...base, ...patch })
// 2026-10-29 12:00 KST
const NOW = Date.parse('2026-10-29T03:00:00Z')

describe('광고 관리 요약', () => {
  it('어제는 한국 날짜 기준이다(UTC로는 아직 전날이어도)', () => {
    expect(yesterdayKst(NOW)).toBe('2026-10-28')
    expect(yesterdayKst(Date.parse('2026-10-28T14:59:00Z'))).toBe('2026-10-27')
  })
  it('지금 켜진 광고는 상태와 기간을 함께 보고 직접·우리 앱으로 나눈다', () => {
    const ads = [
      ad({}), ad({ kind: 'house' }), ad({ kind: 'house', id: 'x' }),
      ad({ status: 'paused' }), ad({ ends_at: endOfKstDay('2026-10-28') }), ad({ starts_at: endOfKstDay('2026-10-29') }),
    ]
    expect(isLive(ads[4], NOW)).toBe(false)
    expect(liveSummary(ads, NOW)).toEqual({ total: 3, direct: 1, house: 2 })
  })
  it('곧 끝나는 광고는 7일 안 종료만, 빠른 순이다', () => {
    const a = ad({ advertiser_name: 'A', ends_at: endOfKstDay('2026-11-05') })
    const b = ad({ advertiser_name: 'B', ends_at: endOfKstDay('2026-10-29') })
    const c = ad({ advertiser_name: 'C', ends_at: endOfKstDay('2026-11-06') })
    const d = ad({ advertiser_name: 'D', status: 'paused', ends_at: endOfKstDay('2026-10-30') })
    const rows = endingSoon([a, b, c, d, ad({})], NOW)
    expect(rows.map((row) => [row.ad.advertiser_name, row.endDate])).toEqual([['B', '2026-10-29'], ['A', '2026-11-05']])
  })
  it('어제 합계는 하나라도 실패하면 null, 없으면 0이다', () => {
    expect(sumDay([{ impressions: 3, clicks: 1 }, { impressions: 4, clicks: 0 }])).toEqual({ impressions: 7, clicks: 1 })
    expect(sumDay([{ impressions: 3, clicks: 1 }, null])).toBeNull()
    expect(sumDay([])).toEqual({ impressions: 0, clicks: 0 })
  })
  it('썸네일은 있는 규격 중 큰 배너부터, 탭 필터와 정렬', () => {
    expect(thumbOf(ad({}))).toBeNull()
    expect(thumbOf(ad({ image_banner_url: 'b', image_medium_rectangle_url: 'm' }))).toEqual({ url: 'b', size: 'BANNER' })
    const list = [ad({ id: '1', priority: 0 }), ad({ id: '2', status: 'paused', priority: 5 }), ad({ id: '3', priority: 5 })]
    expect(filterByStatus(list, 'paused').map((row) => row.id)).toEqual(['2'])
    expect(sortAds(list).map((row) => row.id)).toEqual(['2', '3', '1'])
  })
})
