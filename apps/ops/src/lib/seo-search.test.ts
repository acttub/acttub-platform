import { describe, expect, it } from 'vitest'
import { deriveSeo, groupLabel, pct, position, verdictLabel } from './seo-search'

const sample = {
  ok: true,
  error: null,
  data: {
    site_url: 'https://acttub.com/',
    fetched_at: '2026-09-18T15:40:00+09:00',
    range: { start: '2026-08-22', end: '2026-09-18', note: 'GSC 집계는 2~3일 지연' },
    totals: {
      d7: { clicks: 3, impressions: 120, ctr: 0.025, position: 18.4 },
      d28: { clicks: 9, impressions: 400, ctr: 0.0225, position: 21.0 },
    },
    days: [
      { date: '2026-09-16', clicks: 0, impressions: 4, position: 21.0 },
      { date: '2026-09-17', clicks: 1, impressions: 9, position: 17.2 },
      { date: '2026-09-18', clicks: 2, impressions: 13, position: 16.0 },
    ],
    target_queries: [
      { query: 'AI 연기 코칭', clicks: 2, impressions: 30, ctr: 0.0667, position: 6.2 },
      { query: '연기 학원', clicks: null, impressions: null, ctr: null, position: null },
    ],
    top_queries: [{ query: '연기 코칭', clicks: 1, impressions: 45, ctr: 0.0222, position: 14.8 }],
    page_groups: [
      { group: 'keyword', clicks: 2, impressions: 30, ctr: 0.0667, position: 6.2, pages: 2 },
      { group: 'other', clicks: 0, impressions: 0, ctr: null, position: null, pages: 0 },
    ],
    top_pages: [{ page: '/ai-acting-coaching', clicks: 2, impressions: 30, position: 6.2 }],
    sitemaps: [
      {
        path: 'https://acttub.com/sitemap.xml',
        last_submitted: '2026-09-17T12:00:00Z',
        last_downloaded: '2026-09-18T01:00:00Z',
        submitted: 80,
        errors: 0,
        warnings: 0,
      },
    ],
    index_status: [
      { url: 'https://acttub.com/', verdict: 'PASS', coverage_state: '제출 및 색인 생성됨', last_crawl_time: '2026-09-18T00:00:00Z', error: null },
      { url: 'https://acttub.com/guide', verdict: 'NEUTRAL', coverage_state: 'URL이 Google에 등록되어 있지 않음', last_crawl_time: null, error: null },
      { url: 'https://acttub.com/admissions/cau', verdict: null, coverage_state: null, last_crawl_time: null, error: 'HTTP 429' },
    ],
    site: { sitemap_url_count: 80, health_commit: '80adcde6' },
  },
}

describe('deriveSeo', () => {
  it('정상 스냅샷을 화면 모델로 바꾼다', () => {
    const seo = deriveSeo(sample)
    expect(seo.ok).toBe(true)
    expect(seo.totals.d28).toMatchObject({ clicks: 9, impressions: 400, position: 21.0 })
    expect(seo.days.map((d) => d.impressions)).toEqual([4, 9, 13])
    expect(seo.targetQueries[0]).toMatchObject({ query: 'AI 연기 코칭', position: 6.2 })
    expect(seo.pageGroups[0]).toMatchObject({ group: 'keyword', label: '키워드 페이지', pages: 2 })
    expect(seo.sitemaps[0]).toMatchObject({ submitted: 80, errors: 0 })
    expect(seo.site).toEqual({ sitemapUrlCount: 80, healthCommit: '80adcde6' })
  })

  it('목표 검색어가 GSC 에 없으면 수치가 null 로 남는다 — 0 으로 읽지 않게', () => {
    const seo = deriveSeo(sample)
    expect(seo.targetQueries[1]).toMatchObject({ query: '연기 학원', clicks: null, position: null })
  })

  it('색인 상태는 PASS 만 색인됨이고, 나머지는 GSC 문장을, 조회 실패는 따로 표시한다', () => {
    const seo = deriveSeo(sample)
    expect(seo.indexStatus[0]).toMatchObject({ path: '/', label: '색인됨', indexed: true })
    expect(seo.indexStatus[1]).toMatchObject({ path: '/guide', label: 'URL이 Google에 등록되어 있지 않음', indexed: false })
    expect(seo.indexStatus[2]).toMatchObject({ path: '/admissions/cau', label: '조회 실패', indexed: false, error: 'HTTP 429' })
  })

  it('구역이 없거나 실패면 ok=false 에 사유를 남기고 빈 배열로 그린다 — 화면이 터지지 않는다', () => {
    const missing = deriveSeo(undefined)
    expect(missing.ok).toBe(false)
    expect(missing.error).toContain('수집기')
    expect(missing.targetQueries).toEqual([])
    expect(missing.days).toEqual([])
    const failed = deriveSeo({ ok: false, error: 'GSC 403', data: null })
    expect(failed.ok).toBe(false)
    expect(failed.error).toBe('GSC 403')
  })

  it('필드가 일부 빠진 스냅샷도 기본값으로 채운다', () => {
    const seo = deriveSeo({ ok: true, error: null, data: { totals: { d28: { clicks: 1 } } } })
    expect(seo.ok).toBe(true)
    expect(seo.totals.d28).toMatchObject({ clicks: 1, impressions: null, position: null })
    expect(seo.totals.d7.clicks).toBeNull()
    expect(seo.range.start).toBeNull()
    expect(seo.sitemaps).toEqual([])
  })
})

describe('형식 헬퍼', () => {
  it('ctr 은 비율을 퍼센트 한 자리로, 순위는 소수 한 자리로, 없으면 —', () => {
    expect(pct(0.0345)).toBe('3.5%')
    expect(pct(null)).toBe('—')
    expect(position(6.24)).toBe('6.2')
    expect(position(undefined)).toBe('—')
  })

  it('그룹 이름은 한국어로, 모르는 값은 그대로', () => {
    expect(groupLabel('guide')).toBe('연습 가이드')
    expect(groupLabel('weird')).toBe('weird')
    expect(groupLabel(undefined)).toBe('그 외')
  })

  it('verdict 가 없고 문장도 없으면 미검사', () => {
    expect(verdictLabel(undefined, undefined)).toEqual({ label: '미검사', indexed: false })
    expect(verdictLabel('FAIL', null)).toEqual({ label: '색인 실패', indexed: false })
  })
})
