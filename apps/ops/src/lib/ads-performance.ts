/** /ops/ads 의 인스타 광고 표 — 스냅샷의 ads 구역과 GA4 유입(funnel.contents)을 광고 ID 로 잇는다. */
import { won } from './format'
import type { Snapshot } from './ops-data'
import { at, list, sum, text, type Row } from './rows'
import { dataOf, num } from './snapshot'

/** 비율과 단가. 분모가 없거나 0이면 0이 아니라 아직 값이 없는 것이다. 0처럼 보이면 판단을 그르친다. */
export const ratio = (total: unknown, units: unknown, scale = 1): number | null =>
  typeof total === 'number' && typeof units === 'number' && units > 0 ? (total / units) * scale : null
export const perUnit = (total: unknown, units: unknown): string => won(ratio(total, units))

/** 광고 이름은 게시물 본문 첫 줄이라 줄바꿈이 들어 있다. 앞의 「Instagram 게시물:」은 모두 같아 폭만 먹으므로 뗀다. */
export const adName = (value: unknown): string => String(value ?? '').replace(/\s+/g, ' ').replace(/^Instagram 게시물:\s*/, '').trim()

/**
 * 게재 상태. ⚠️ `effective_status` 만 보면 틀린다 — **Meta 는 기간이 끝나도 ACTIVE 로 남겨둔다**(2026-08-01 실측).
 * 그래서 일정을 먼저 보고, 끝났으면 상태와 무관하게 완료다.
 *
 * `노출 전` 은 추측이 아니라 노출 0 이라는 사실 그대로다. Meta 는 광고 관리자의 "준비 중" 을 API 로 안 준다.
 * 그래서 심사 여부를 지어내지 않고 "아직 안 나갔다" 까지만 적는다.
 */
export function adStatus(row: Row): string | null {
  if (at(row.end_time) <= Date.now()) return '완료됨'
  if (at(row.start_time) > Date.now()) return '예약됨'
  const status = text(row.effective_status) ?? ''
  if (['PENDING_REVIEW', 'IN_PROCESS', 'PREAPPROVED'].includes(status)) return '심사중'
  if (/(^|_)PAUSED$/.test(status)) return '꺼짐'
  if (status === 'ACTIVE') return Number(row.impressions) > 0 ? '게재중' : '노출 전'
  return status || null
}

const DESTINATIONS: Record<string, string> = { WEBSITE: '웹사이트', INSTAGRAM_PROFILE: '인스타 프로필', UNDEFINED: '미지정' }
export const adDestination = (value: string | null | undefined): string => (value ? DESTINATIONS[value] ?? value : '—')

export function deriveAdsPerformance(snapshot: Snapshot) {
  const ads = dataOf(snapshot, 'ads') ?? {}
  const totals = ads.totals ?? {}
  const window7d = ads.basis?.window_7d ?? {}
  const window7dError = window7d.error ? String(window7d.error) : null
  const window7dAvailable = !window7dError && typeof window7d.date_start === 'string' && typeof window7d.date_stop === 'string'
  const in7d = (value: unknown) => (window7dAvailable ? num(value) : null)

  const contents = list(dataOf(snapshot, 'funnel')?.contents)
  const adRows = list(ads.ads).map((row) => {
    // Meta 의 ad_id 는 GA4 수동 광고 콘텐츠(content)에 그대로 들어온다.
    const matches = row.ad_id == null ? [] : contents.filter((item) => String(item.content) === String(row.ad_id))
    const matched = matches.length > 0
    const sessions = (core: boolean) =>
      in7d(matched ? sum(matches.filter((item) => (item.host === 'acttub.com') === core).map((item) => num(item.seven_days_sessions) ?? 0)) : null)
    const landing7d = in7d(row.landing_page_views_7d)
    return {
      row, matched, landing7d, spend7d: in7d(row.spend_7d), coreSessions: sessions(true), subSessions: sessions(false),
      /** 7일 링크 클릭이 있는데 랜딩 도착이 0이다. 인스타 프로필로 보내는 광고다. */
      toProfile: landing7d === 0 && Number(row.link_clicks_7d) > 0,
    }
  })
  return {
    ads, totals, window7d, window7dError, window7dAvailable, adRows,
    averageLinkCtr: ratio(totals.link_clicks, totals.impressions, 100),
    trackedAdsCount: adRows.filter((ad) => ad.matched).length,
    untrackedSpend7d: in7d(sum(adRows.filter((ad) => !ad.matched).map((ad) => ad.spend7d ?? 0))),
    hasProfileLandingZero7d: adRows.some((ad) => ad.toProfile),
  }
}
