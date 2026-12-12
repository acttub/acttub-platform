/**
 * `sections.naver_ads` — 네이버 검색광고(파워링크) 캠페인·키워드·소재 성과를 화면 모델로 바꾼다.
 *
 * 숫자는 수집기(볼트 도구/ops-snapshot.py 의 collect_naver_ads)가 15분마다 네이버 검색광고 API 에서 읽는다.
 * 기간 합계는 최근 30일, 오늘 값은 KST 오늘, 일별은 14일이다. 네이버 보고는 1시간가량 늦을 수 있다.
 * 구역이 없거나 필드가 빠져도 화면이 죽지 않게 기본값을 채운다.
 */
import type { Section } from './ops-data'

export type NaverStat = {
  impressions: number | null
  clicks: number | null
  cost: number | null
  ctr: number | null
  cpc: number | null
  avgRank: number | null
}

export type NaverAdsView = {
  ok: boolean
  error: string | null
  fetchedAt: string | null
  bizmoney: number | null
  window: { since: string | null; until: string | null }
  totals: NaverStat
  today: NaverStat
  campaigns: Array<{
    id: string
    name: string
    status: string
    statusReason: string | null
    dailyBudget: number | null
    periodStart: string | null
    periodEnd: string | null
    window: NaverStat
    today: NaverStat
  }>
  adgroups: Array<{ id: string; name: string; status: string; statusReason: string | null; bid: number | null }>
  keywords: Array<{ id: string; keyword: string; status: string; statusReason: string | null; bid: number | null; window: NaverStat }>
  ads: Array<{
    id: string
    headline: string
    description: string
    landingUrl: string | null
    status: string
    statusReason: string | null
    window: NaverStat
  }>
  daily: Array<{ date: string; impressions: number; clicks: number; cost: number }>
}

const num = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null)
const str = (value: unknown): string | null => (typeof value === 'string' && value ? value : null)
const arr = (value: unknown): any[] => (Array.isArray(value) ? value : [])

const stat = (row: any): NaverStat => ({
  impressions: num(row?.impressions),
  clicks: num(row?.clicks),
  cost: num(row?.cost),
  ctr: num(row?.ctr),
  cpc: num(row?.cpc),
  avgRank: num(row?.avg_rank),
})

/** 네이버 상태 코드를 사람이 읽는 말로. 모르는 코드는 그대로 보인다. */
const STATUS_REASON: Record<string, string> = {
  ELIGIBLE: '노출 가능',
  PAUSED: '일시 중지',
  CAMPAIGN_PAUSED: '캠페인 중지',
  GROUP_PAUSED: '광고그룹 중지',
  BUSINESS_CHANNEL_UNDER_REVIEW: '비즈채널 검토중',
  BUSINESS_CHANNEL_REJECTED: '비즈채널 반려',
  KEYWORD_UNDER_REVIEW: '검토중',
  AD_UNDER_REVIEW: '검토중',
  KEYWORD_REJECTED: '반려',
  AD_REJECTED: '반려',
  KEYWORD_PAUSED: '꺼 둠',
  AD_PAUSED: '꺼 둠',
  CAMPAIGN_LIMITED_BY_BUDGET: '예산 소진',
  GROUP_LIMITED_BY_BUDGET: '예산 소진',
  CAMPAIGN_PENDING: '시작 전',
  CAMPAIGN_ENDED: '기간 종료',
  CAMPAIGN_PERIOD_ENDED: '기간 종료',
  BIZMONEY_SHORTAGE: '비즈머니 부족',
}

export function naverStatusLabel(status: string | null, reason: string | null): string {
  // 사유가 있으면 사유가 더 구체적이다(PAUSED 의 이유가 검토중인지 꺼 둔 건지). 모르는 사유는 코드 그대로.
  if (reason) return STATUS_REASON[reason] ?? reason
  if (status) return STATUS_REASON[status] ?? status
  return '—'
}

export function deriveNaverAds(section: Section | undefined | null): NaverAdsView {
  const data = section?.ok && section.data && typeof section.data === 'object' ? (section.data as any) : null
  const empty: NaverAdsView = {
    ok: false,
    error: section ? (section.error ?? '수집 안 함') : '수집기가 아직 이 구역을 보내지 않는다',
    fetchedAt: null,
    bizmoney: null,
    window: { since: null, until: null },
    totals: stat(null),
    today: stat(null),
    campaigns: [],
    adgroups: [],
    keywords: [],
    ads: [],
    daily: [],
  }
  if (!data) return empty

  return {
    ok: true,
    error: null,
    fetchedAt: str(data.fetched_at),
    bizmoney: num(data.bizmoney),
    window: { since: str(data.window?.since), until: str(data.window?.until) },
    totals: stat(data.totals),
    today: stat(data.totals_today),
    campaigns: arr(data.campaigns).map((row) => ({
      id: String(row?.id ?? ''),
      name: str(row?.name) ?? '이름 없음',
      status: str(row?.status) ?? '',
      statusReason: str(row?.status_reason),
      dailyBudget: num(row?.daily_budget),
      periodStart: str(row?.period_start),
      periodEnd: str(row?.period_end),
      window: stat(row?.window),
      today: stat(row?.today),
    })),
    adgroups: arr(data.adgroups).map((row) => ({
      id: String(row?.id ?? ''),
      name: str(row?.name) ?? '이름 없음',
      status: str(row?.status) ?? '',
      statusReason: str(row?.status_reason),
      bid: num(row?.bid),
    })),
    keywords: arr(data.keywords).map((row) => ({
      id: String(row?.id ?? ''),
      keyword: str(row?.keyword) ?? '—',
      status: str(row?.status) ?? '',
      statusReason: str(row?.status_reason),
      bid: num(row?.bid),
      window: stat(row?.window),
    })),
    ads: arr(data.ads).map((row) => ({
      id: String(row?.id ?? ''),
      headline: str(row?.headline) ?? '—',
      description: str(row?.description) ?? '',
      landingUrl: str(row?.landing_url),
      status: str(row?.status) ?? '',
      statusReason: str(row?.status_reason),
      window: stat(row?.window),
    })),
    daily: arr(data.daily)
      .filter((row) => str(row?.date))
      .map((row) => ({
        date: String(row.date),
        impressions: num(row?.impressions) ?? 0,
        clicks: num(row?.clicks) ?? 0,
        cost: num(row?.cost) ?? 0,
      })),
  }
}
