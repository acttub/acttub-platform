/** /ops/ads 의 인스타 광고 표 — 스냅샷의 ads 구역과 GA4 유입(funnel.contents)을 광고 ID 로 잇는다. */
import { won, type Snapshot } from './ops-data'

/** 단가. 분모가 0이면 "0원"이 아니라 아직 값이 없는 것이다. */
export function perUnit(total: unknown, units: unknown) {
  if (typeof total !== 'number' || typeof units !== 'number' || units <= 0) return '—'
  return won(total / units)
}

/**
 * 광고 이름은 게시물 본문 첫 줄이라 줄바꿈이 들어 있다 — 표에서는 한 줄로 만든다.
 * 앞의 'Instagram 게시물:' 은 스물한 개가 전부 같아 폭만 먹으므로 뗀다.
 */
export function adName(value: unknown) {
  return String(value ?? '')
    .replace(/\s+/g, ' ')
    .replace(/^Instagram 게시물:\s*/, '')
    .trim()
}

/** 비율 지표는 분모가 없으면 계산하지 않는다. 0처럼 보이면 판단을 그르친다. */
export function ratio(total: unknown, units: unknown): number | null {
  if (typeof total !== 'number' || typeof units !== 'number' || units <= 0) return null
  return total / units
}

/**
 * 게재 상태. ⚠️ `effective_status` 만 보면 틀린다 — **Meta 는 기간이 끝나도
 * ACTIVE 로 남겨둔다.** 2026-08-01 실측에서 종료일이 지난 광고 다섯 건이
 * 전부 ACTIVE 였다. 그래서 일정을 먼저 보고, 끝났으면 상태와 무관하게 완료다.
 *
 * `노출 전` 은 추측이 아니라 노출 0 이라는 사실 그대로다. Meta 는 광고
 * 관리자 화면에 "준비 중" 을 보여주지만 그 상태를 API 로는 안 준다 —
 * PENDING_REVIEW 가 오는 걸 본 적이 없다. 그래서 심사 여부를 지어내지 않고
 * "아직 안 나갔다" 까지만 적는다.
 */
export function adStatus(row: any): string | null {
  const raw = typeof row?.effective_status === 'string' ? row.effective_status : ''
  const status = raw.trim()
  const now = Date.now()
  const end = Date.parse(String(row?.end_time ?? ''))
  const start = Date.parse(String(row?.start_time ?? ''))
  if (Number.isFinite(end) && end <= now) return '완료됨'
  if (Number.isFinite(start) && start > now) return '예약됨'
  if (!status) return null
  if (status === 'PENDING_REVIEW' || status === 'IN_PROCESS' || status === 'PREAPPROVED')
    return '심사중'
  if (status === 'PAUSED' || status.endsWith('_PAUSED')) return '꺼짐'
  if (status === 'ACTIVE') return Number(row?.impressions ?? 0) > 0 ? '게재중' : '노출 전'
  return raw
}

export function adDestination(value: unknown) {
  const destination = String(value ?? '')
  if (!destination) return '—'
  if (destination === 'WEBSITE') return '웹사이트'
  if (destination === 'INSTAGRAM_PROFILE') return '인스타 프로필'
  if (destination === 'UNDEFINED') return '미지정'
  return destination
}

export function monthDay(value: unknown) {
  if (typeof value !== 'string' || !value) return '—'
  const matched = value.match(/^\d{4}-(\d{2})-(\d{2})/)
  return matched ? `${Number(matched[1])}/${Number(matched[2])}` : '—'
}

export function deriveAdsPerformance(snapshot: Snapshot) {
  const section = snapshot.sections.ads
  const ads: Record<string, any> = section?.data ?? {}
  const linkCtr = ratio(ads.totals?.link_clicks, ads.totals?.impressions)
  const window7d = ads.basis?.window_7d ?? {}
  const window7dError = window7d.error ? String(window7d.error) : null
  const window7dAvailable = !window7dError && typeof window7d.date_start === 'string' && typeof window7d.date_stop === 'string'

  // Meta 의 ad_id 는 GA4 수동 광고 콘텐츠(content)에 그대로 들어온다.
  const contents: any[] = Array.isArray(snapshot.sections.funnel?.data?.contents) ? snapshot.sections.funnel.data.contents : []
  const adRows = (Array.isArray(ads.ads) ? ads.ads : []).map((row: any) => {
    const adId = row?.ad_id === null || row?.ad_id === undefined ? null : String(row.ad_id)
    const matches = adId === null ? [] : contents.filter((item) => String(item?.content) === adId)
    const sessions = (core: boolean) => matches
      .filter((item) => (item?.host === 'acttub.com') === core && typeof item?.seven_days_sessions === 'number')
      .reduce((sum, item) => sum + item.seven_days_sessions, 0)
    const matched = matches.length > 0
    return { row, matched, coreSessions: matched ? sessions(true) : null, subSessions: matched ? sessions(false) : null }
  }) as Array<{ row: any; matched: boolean; coreSessions: number | null; subSessions: number | null }>

  return {
    section,
    ads,
    averageLinkCtr: linkCtr === null ? null : linkCtr * 100,
    window7d,
    window7dError,
    window7dAvailable,
    adRows,
    trackedAdsCount: adRows.filter((item) => item.matched).length,
    untrackedSpend7d: window7dAvailable
      ? adRows.filter((item) => !item.matched).reduce((sum, item) => sum + (typeof item.row.spend_7d === 'number' ? item.row.spend_7d : 0), 0)
      : null,
    hasProfileLandingZero7d: window7dAvailable
      && adRows.some(({ row }) => row.landing_page_views_7d === 0 && Number(row.link_clicks_7d) > 0),
  }
}
