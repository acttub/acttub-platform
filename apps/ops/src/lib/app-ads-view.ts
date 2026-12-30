/**
 * 광고 관리 화면용 계산(SOMA-876). 서버(.astro)와 테스트에서 쓰는 순수 함수만 둔다.
 * 날짜는 모두 한국(KST) 기준이다.
 */
import { AD_SIZES, addDays, endsAtToDate, kstToday, type AdSize, type AppAd, type SlotShare } from './app-ads'

/** 지금 켜져 있다 = 진행 중 상태이고 기간 안. */
export const isLive = (ad: AppAd, now = Date.now()): boolean =>
  ad.status === 'active' && (!ad.starts_at || Date.parse(ad.starts_at) <= now) && (!ad.ends_at || now < Date.parse(ad.ends_at))

export function liveSummary(ads: AppAd[], now = Date.now()): { total: number; direct: number; house: number } {
  const live = ads.filter((ad) => isLive(ad, now))
  return { total: live.length, direct: live.filter((ad) => ad.kind === 'direct').length, house: live.filter((ad) => ad.kind === 'house').length }
}

/** 어제(한국 날짜). */
export const yesterdayKst = (now = Date.now()): string => addDays(kstToday(now), -1)

/** 진행 중이고 종료일이 오늘부터 days일 안인 광고. 종료일이 빠른 순. */
export function endingSoon(ads: AppAd[], now = Date.now(), days = 7): { ad: AppAd; endDate: string }[] {
  const today = kstToday(now)
  const limit = addDays(today, days)
  return ads
    .filter((ad) => isLive(ad, now))
    .map((ad) => ({ ad, endDate: endsAtToDate(ad.ends_at) }))
    .filter((row): row is { ad: AppAd; endDate: string } => !!row.endDate && row.endDate >= today && row.endDate <= limit)
    .sort((a, b) => a.endDate.localeCompare(b.endDate))
}

export type DayTotals = { impressions: number; clicks: number }
/** 광고별 어제 통계 결과(실패는 null)를 합친다. 하나라도 실패하면 합계를 믿을 수 없어 null. */
export function sumDay(results: (DayTotals | null)[]): DayTotals | null {
  if (results.length === 0) return { impressions: 0, clicks: 0 }
  if (results.some((row) => row === null)) return null
  return results.reduce<DayTotals>((sum, row) => ({ impressions: sum.impressions + row!.impressions, clicks: sum.clicks + row!.clicks }), { impressions: 0, clicks: 0 })
}

export const adName = (ad: AppAd | null): string => ad?.advertiser_name || ad?.headline || '(이름 없음)'

/** 「ACTI 20% · Pro 홍보 30% · AdMob 50%」. 몫은 서버가 계산한 값 그대로다. */
export const shareText = (showing: SlotShare[]): string =>
  showing.map(({ kind, ad, percent }) => `${kind === 'NETWORK' ? 'AdMob' : kind === 'NONE' ? '안 나감' : adName(ad)} ${percent}%`).join(' · ')

/** 광고의 규격별 배너 주소. 없으면 null. */
export const bannerUrl = (ad: AppAd, size: AdSize): string | null => ad[`${AD_SIZES[size].field}_url`] ?? null

/** 목록 썸네일: 큰 배너 → 배너 → 중간 사각형 순으로 있는 것. */
export function thumbOf(ad: AppAd): { url: string; size: AdSize } | null {
  for (const size of ['LARGE_BANNER', 'BANNER', 'MEDIUM_RECTANGLE'] as AdSize[]) {
    const url = bannerUrl(ad, size)
    if (url) return { url, size }
  }
  return null
}

export type StatusFilter = 'active' | 'paused' | 'ended'
export const filterByStatus = (ads: AppAd[], status: StatusFilter): AppAd[] => ads.filter((ad) => ad.status === status)

/** 목록 정렬: 켜진 것 → 우선순위 높은 것 → 최근 것. */
export const sortAds = (ads: AppAd[]): AppAd[] =>
  [...ads].sort((a, b) => b.priority - a.priority || b.created_at.localeCompare(a.created_at))

/** 우리 앱 광고에서 자주 쓰는 앱 안 경로. `/auditions` 는 새 앱에서 커뮤니티 탭 「오디션」 분류로 넘어가고, 옛 앱에는 그 화면이 있다(SOMA-1268). */
export const APP_PATHS = ['/pro', '/challenges', '/reading', '/auditions', '/admissions'] as const
