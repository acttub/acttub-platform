/**
 * `sections.naver_ads` — 네이버 검색광고(파워링크) 캠페인·키워드·소재 성과.
 *
 * 숫자는 수집기(볼트 도구/ops-snapshot.py 의 collect_naver_ads)가 15분마다 네이버 검색광고 API 에서 읽는다.
 * 기간 합계는 최근 30일, 오늘 값은 KST 오늘, 일별은 14일이다. 네이버 보고는 1시간가량 늦을 수 있다.
 * 구역이 없거나 칸이 빠지거나 틀려도 화면이 죽지 않게 기본값으로 읽는다.
 */
import { z } from 'astro/zod'
import type { Section } from './ops-data'
import { list } from './rows'

const number = z.number().nullable().catch(null)
const words = z.string().min(1).nullable().catch(null)
const named = (fallback: string) => z.string().min(1).catch(fallback)
/** 빠졌거나 모양이 다른 묶음은 빈 묶음으로 보고 칸마다 기본값을 채운다. */
const box = <Shape extends z.ZodRawShape>(shape: Shape) => z.preprocess((value: any) => ({ ...value }), z.object(shape))
const rows = <Shape extends z.ZodRawShape>(shape: Shape) => z.preprocess(list, z.array(box(shape)))

const results = box({ impressions: number, clicks: number, cost: number, ctr: number, cpc: number, avg_rank: number })
const state = { status: words, status_reason: words }
const naverAds = box({
  fetched_at: words,
  bizmoney: number,
  window: box({ since: words, until: words }),
  totals: results,
  totals_today: results,
  campaigns: rows({ name: named('이름 없음'), ...state, daily_budget: number, period_start: words, period_end: words, window: results }),
  adgroups: rows({ name: named('이름 없음'), ...state, bid: number }),
  keywords: rows({ keyword: named('—'), ...state, bid: number, window: results }),
  ads: rows({ headline: named('—'), description: z.string().catch(''), ...state, window: results }),
  daily: rows({ date: words, impressions: z.number().catch(0), clicks: z.number().catch(0), cost: z.number().catch(0) })
    .transform((days) => days.filter(({ date }) => date)),
})

export function deriveNaverAds(section: Section | undefined | null) {
  const data = section?.ok ? section.data : null
  const error = data ? null : section ? section.error ?? '수집 안 함' : '수집기가 아직 이 구역을 보내지 않는다'
  return { ok: !!data, error, ...naverAds.parse(data) }
}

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
/** 사유가 있으면 사유가 더 구체적이다(PAUSED 의 이유가 검토중인지 꺼 둔 건지). */
export function naverStatusLabel(status: string | null, reason: string | null): string {
  const code = reason || status
  return code ? STATUS_REASON[code] ?? code : '—'
}
