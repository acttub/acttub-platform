/**
 * `sections.seo` — Google Search Console 구역을 화면 모델로 바꾼다. (SOMA-536)
 *
 * 숫자는 수집기가 Search Console API 로 읽어 스냅샷에 넣는다. 스키마의 정본은
 * `collector/seo_section.py` 의 머리말이다. 여기서는 그 JSON 을 **안전하게** 읽기만
 * 한다 — 구역이 없거나 필드가 빠져도 화면이 500 으로 죽지 않게 기본값을 채운다.
 * 네이버 서치어드바이저는 API 가 없어 이 구역에 없다 — 카드는 링크만 둔다.
 */
import type { Section } from './ops-data'

export type SeoTotals = {
  clicks: number | null
  impressions: number | null
  ctr: number | null
  position: number | null
}

export type SeoQuery = { query: string } & SeoTotals

export type SeoView = {
  ok: boolean
  error: string | null
  fetchedAt: string | null
  range: { start: string | null; end: string | null; note: string | null }
  totals: { d7: SeoTotals; d28: SeoTotals }
  days: Array<{ date: string; clicks: number; impressions: number; position: number | null }>
  targetQueries: SeoQuery[]
  topQueries: SeoQuery[]
  pageGroups: Array<{ group: string; label: string; pages: number | null } & SeoTotals>
  topPages: Array<{ page: string; clicks: number | null; impressions: number | null; position: number | null }>
  sitemaps: Array<{
    path: string
    lastSubmitted: string | null
    lastDownloaded: string | null
    submitted: number | null
    errors: number | null
    warnings: number | null
  }>
  indexStatus: Array<{
    url: string
    path: string
    verdict: string | null
    coverageState: string | null
    label: string
    indexed: boolean
    lastCrawlTime: string | null
    error: string | null
  }>
  site: { sitemapUrlCount: number | null; healthCommit: string | null }
}

const num = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null)
const str = (value: unknown): string | null => (typeof value === 'string' && value ? value : null)
const arr = (value: unknown): any[] => (Array.isArray(value) ? value : [])

function totals(input: any): SeoTotals {
  return {
    clicks: num(input?.clicks),
    impressions: num(input?.impressions),
    ctr: num(input?.ctr),
    position: num(input?.position),
  }
}

/** GSC 의 ctr 은 0~1 비율이다. 0.034 → "3.4%". 값이 없으면 "—". */
export function pct(value: number | null | undefined): string {
  if (value == null) return '—'
  return `${(value * 100).toFixed(1)}%`
}

/** 평균 순위는 소수 한 자리. 1 에 가까울수록 위다. */
export function position(value: number | null | undefined): string {
  if (value == null) return '—'
  return value.toFixed(1)
}

const GROUP_LABEL: Record<string, string> = {
  landing: '랜딩·앱',
  keyword: '키워드 페이지',
  guide: '연습 가이드',
  admissions: '입시 정보',
  other: '그 외',
}

export function groupLabel(group: unknown): string {
  const key = typeof group === 'string' ? group : ''
  return GROUP_LABEL[key] ?? (key || '그 외')
}

/**
 * URL 검사 결과를 한 단어로. verdict 가 PASS 면 색인됐다. 그 외에는 GSC 가 주는 coverageState
 * 문장("URL이 Google에 등록되어 있지 않음" 등)이 가장 정확하니 그대로 보여 준다.
 */
export function verdictLabel(verdict: unknown, coverageState: unknown): { label: string; indexed: boolean } {
  if (verdict === 'PASS') return { label: '색인됨', indexed: true }
  const state = str(coverageState)
  if (state) return { label: state, indexed: false }
  if (verdict === 'FAIL') return { label: '색인 실패', indexed: false }
  return { label: '미검사', indexed: false }
}

function pathOf(url: string): string {
  try {
    return new URL(url).pathname
  } catch {
    return url
  }
}

export function deriveSeo(section: Section | undefined | null): SeoView {
  const data = section?.ok && section.data && typeof section.data === 'object' ? section.data : null
  const empty: SeoView = {
    ok: false,
    error: section ? (section.error ?? '수집 안 함') : '수집기가 아직 이 구역을 보내지 않는다',
    fetchedAt: null,
    range: { start: null, end: null, note: null },
    totals: { d7: totals(null), d28: totals(null) },
    days: [],
    targetQueries: [],
    topQueries: [],
    pageGroups: [],
    topPages: [],
    sitemaps: [],
    indexStatus: [],
    site: { sitemapUrlCount: null, healthCommit: null },
  }
  if (!data) return empty

  const query = (row: any): SeoQuery => ({ query: String(row?.query ?? '—'), ...totals(row) })

  return {
    ok: true,
    error: null,
    fetchedAt: str(data.fetched_at),
    range: { start: str(data.range?.start), end: str(data.range?.end), note: str(data.range?.note) },
    totals: { d7: totals(data.totals?.d7), d28: totals(data.totals?.d28) },
    days: arr(data.days)
      .filter((row) => typeof row?.date === 'string')
      .map((row) => ({
        date: row.date,
        clicks: num(row.clicks) ?? 0,
        impressions: num(row.impressions) ?? 0,
        position: num(row.position),
      })),
    targetQueries: arr(data.target_queries).map(query),
    topQueries: arr(data.top_queries).map(query),
    pageGroups: arr(data.page_groups).map((row) => ({
      group: String(row?.group ?? 'other'),
      label: groupLabel(row?.group),
      pages: num(row?.pages),
      ...totals(row),
    })),
    topPages: arr(data.top_pages).map((row) => ({
      page: String(row?.page ?? '—'),
      clicks: num(row?.clicks),
      impressions: num(row?.impressions),
      position: num(row?.position),
    })),
    sitemaps: arr(data.sitemaps).map((row) => ({
      path: String(row?.path ?? '—'),
      lastSubmitted: str(row?.last_submitted),
      lastDownloaded: str(row?.last_downloaded),
      submitted: num(row?.submitted),
      errors: num(row?.errors),
      warnings: num(row?.warnings),
    })),
    indexStatus: arr(data.index_status)
      .filter((row) => typeof row?.url === 'string')
      .map((row) => {
        const { label, indexed } = verdictLabel(row.verdict, row.coverage_state)
        return {
          url: row.url,
          path: pathOf(row.url),
          verdict: str(row.verdict),
          coverageState: str(row.coverage_state),
          label: str(row.error) ? `조회 실패` : label,
          indexed,
          lastCrawlTime: str(row.last_crawl_time),
          error: str(row.error),
        }
      }),
    site: { sitemapUrlCount: num(data.site?.sitemap_url_count), healthCommit: str(data.site?.health_commit) },
  }
}
