/**
 * 앱 가입 직후 "액터브를 처음 어디서 알게 됐어요?" 자기 응답(SOMA-649)을 같은 기간 앱 가입 코호트로 센다.
 *
 * 이 값은 배우의 기억이고 Airbridge 설치 귀속과 같은 뜻이 아니다. 둘을 합치지 않고 나란히 놓는다 —
 * 답마다 Airbridge 쪽에서 무엇으로 잡혔는지(채널 식별 · 미귀속 · 기록 없음)를 옆 칸에 세서, 귀속이 놓친 몫을 가늠한다.
 * 웹 가입은 이 질문을 받지 않으므로 세지 않는다. '기타' 직접 입력은 운영 API 가 주지 않는다.
 */
import { GROWTH_PERIODS, SOURCE_UNATTRIBUTED, attributionSourceLabel, growthPlatform, type GrowthPeriod } from './growth-funnel'

export const DISCOVERY_SOURCE_LABELS: Record<string, string> = {
  instagram: '인스타그램',
  naver_search: '네이버 검색',
  google_youtube: '구글·유튜브',
  app_store_search: '앱스토어·플레이스토어 검색',
  friend: '친구·지인 추천',
  academy_school: '연기학원·학교·극단',
  community: '필름메이커스 같은 커뮤니티',
  other: '기타',
}
export const INSTAGRAM_DETAIL_LABELS: Record<string, string> = {
  ad: '광고로',
  official_post: '액터브 계정 게시물',
  other_post: '다른 사람 게시물',
  unknown: '기억 안 나요',
}
export const DISCOVERY_SKIPPED = '건너뜀'

export type DiscoveryRow = {
  key: string
  label: string
  answers: number
  /** Airbridge 가 채널을 식별한 수와 그 채널별 수 */
  identified: number
  identifiedChannels: Array<{ channel: string; count: number }>
  unattributed: number
  missing: number
}
export type DiscoveryView =
  | { status: 'unavailable'; reason: string }
  | { status: 'pending'; reason: string; appSignups: number }
  | {
      status: 'ready'
      period: GrowthPeriod
      since: string | null
      appSignups: number
      answered: number
      skipped: number
      notAsked: number
      bySource: DiscoveryRow[]
      instagramDetails: Array<{ key: string; label: string; count: number }>
    }

const KST = 9 * 60 * 60 * 1000
const DAY = 24 * 60 * 60 * 1000
const text = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)
const kstDay = (v: string | null): string | null => {
  if (!v) return null
  const time = new Date(v).getTime()
  return Number.isNaN(time) ? null : new Date(time + KST).toISOString().slice(0, 10)
}
const emptyRow = (key: string, label: string): DiscoveryRow => ({
  key, label, answers: 0, identified: 0, identifiedChannels: [], unattributed: 0, missing: 0,
})

export function deriveDiscoveryAnswers(
  core: unknown,
  options: { asOfMs?: number; period?: GrowthPeriod } = {},
): DiscoveryView {
  const record = core && typeof core === 'object' ? (core as Record<string, unknown>) : null
  if (!record) return { status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다' }
  if (!Array.isArray(record.signup_rows)) return { status: 'unavailable', reason: '운영 API가 signup_rows를 주지 않았다' }
  const period = options.period && GROWTH_PERIODS.includes(options.period) ? options.period : 30
  const asOfMs = options.asOfMs ?? Date.now()
  const today = new Date(asOfMs + KST).toISOString().slice(0, 10)
  const since = period === 'all' ? null : new Date(new Date(`${today}T00:00:00Z`).getTime() - (period - 1) * DAY).toISOString().slice(0, 10)

  const attributionByActor = new Map<string, Record<string, unknown>>()
  for (const raw of Array.isArray(record.signup_attributions) ? record.signup_attributions : []) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (item && actor && text(item.channel) && !attributionByActor.has(actor)) attributionByActor.set(actor, item)
  }

  // 구버전 서버는 칸이 아예 없다. 한 행이라도 칸이 있으면 새 서버로 본다(빈 원장도 새 서버로 보지 않는다).
  const fieldReady = record.signup_rows.some((r) => r && typeof r === 'object' && 'discovery_answered' in (r as object))
  let appSignups = 0
  let answered = 0
  let skipped = 0
  let notAsked = 0
  const rows = new Map<string, DiscoveryRow>()
  const details = new Map<string, number>()
  const seen = new Set<string>()
  for (const raw of record.signup_rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    const signupAt = text(item?.signup_at)
    const signupDay = kstDay(signupAt)
    if (!item || !actor || !signupDay || seen.has(actor)) continue
    if ((since && signupDay < since) || signupDay > today || new Date(signupAt!).getTime() > asOfMs) continue
    if (growthPlatform(text(item.device), text(item.platform)) === '웹') continue
    seen.add(actor)
    appSignups += 1
    if (!fieldReady) continue
    if (item.discovery_answered !== true) {
      notAsked += 1
      continue
    }
    const source = text(item.discovery_source)
    if (!source) skipped += 1
    else answered += 1
    const key = source ?? DISCOVERY_SKIPPED
    const row = rows.get(key) ?? emptyRow(key, source ? DISCOVERY_SOURCE_LABELS[source] ?? source : DISCOVERY_SKIPPED)
    row.answers += 1
    const attribution = attributionByActor.get(actor)
    if (!attribution) row.missing += 1
    else {
      const label = attributionSourceLabel(attribution)
      if (label === SOURCE_UNATTRIBUTED) row.unattributed += 1
      else {
        row.identified += 1
        const hit = row.identifiedChannels.find((c) => c.channel === label)
        if (hit) hit.count += 1
        else row.identifiedChannels.push({ channel: label, count: 1 })
      }
    }
    rows.set(key, row)
    if (source === 'instagram') {
      const detail = text(item.discovery_detail) ?? 'none'
      details.set(detail, (details.get(detail) ?? 0) + 1)
    }
  }
  if (!fieldReady) {
    return { status: 'pending', reason: '운영 API가 아직 유입 경로 자기 응답 칸을 주지 않는다(서버 배포 전)', appSignups }
  }
  const order = Object.keys(DISCOVERY_SOURCE_LABELS)
  const rank = (key: string) => (key === DISCOVERY_SKIPPED ? 99 : key === 'other' ? 98 : 0)
  const bySource = [...rows.values()]
    .map((row) => ({ ...row, identifiedChannels: [...row.identifiedChannels].sort((a, b) => b.count - a.count || a.channel.localeCompare(b.channel)) }))
    .sort((a, b) => rank(a.key) - rank(b.key) || b.answers - a.answers || order.indexOf(a.key) - order.indexOf(b.key))
  const instagramDetails = [...Object.keys(INSTAGRAM_DETAIL_LABELS), 'none']
    .filter((key) => details.has(key))
    .map((key) => ({ key, label: INSTAGRAM_DETAIL_LABELS[key] ?? '세부 답 없음', count: details.get(key)! }))
  return { status: 'ready', period, since, appSignups, answered, skipped, notAsked, bySource, instagramDetails }
}
