/**
 * 가입 계정의 유입 광고(SOMA-588) — 운영 API ops-core 의 `signup_attributions` 를 화면 모양으로 바꾼다.
 *
 * 앱이 이 기기에서 새로 가입한 계정에 Airbridge 설치 귀속(채널·캠페인·광고 세트·소재)을 한 번 붙인다.
 * 운영 API 는 팀을 빼고 가명(배우 xxxxxxxx)과 광고 이름만 준다. 광고 관리자는 가입을 수로만 세므로,
 * 여기서 가명을 activity_rows 와 이어 "그 광고로 온 사람이 실제로 무엇을 썼고 어디까지 갔는가"를 본다.
 *
 * 필드가 없으면(서버 배포 전·운영 API 실패) 0건으로 바꾸지 않고 unavailable 로 둔다.
 * 완료 판정은 activity-completion.ts 를 그로스 퍼널과 함께 쓴다.
 */

import { buildActivityCompletion } from './activity-completion'

export type AttributionFeature = 'coaching' | 'reading' | 'challenge'
export const ATTRIBUTION_FEATURES: AttributionFeature[] = ['coaching', 'reading', 'challenge']

/** 가입 뒤 어디까지 갔는가 — 뒤 단계는 앞 단계를 포함한다. */
export type ProgressStage = 'signup' | 'started' | 'completed' | 'returned'
export const PROGRESS_STAGES: ProgressStage[] = ['signup', 'started', 'completed', 'returned']
export const PROGRESS_LABELS: Record<ProgressStage, string> = {
  signup: '가입만',
  started: '기능 시작',
  completed: '1회 이상 완료',
  returned: '다른 날 다시 옴',
}

export type SignupAttributionRow = {
  actor: string
  signupAt: string | null
  platform: string
  channel: string
  source: string
  medium: string | null
  campaign: string | null
  adGroup: string | null
  adCreative: string | null
  /** 같은 가명의 활동 원장 건수(코칭·리딩·챌린지). */
  activities: number
  /** 그중 완료 상태인 건수. */
  completed: number
  /** 활동한 날 수(KST 날짜 기준). */
  activeDays: number
  /** 기능별 활동 건수. */
  featureCounts: Record<AttributionFeature, number>
  /** 쓴 기능 이름(activity_rows.feature) — 중복 없이. */
  features: string[]
  firstActivityAt: string | null
  lastActivityAt: string | null
  /** 가장 멀리 간 단계. */
  stage: ProgressStage
}

export type CampaignSummary = {
  key: string
  channel: string
  source: string
  medium: string | null
  campaign: string | null
  signups: number
  /** 한 번이라도 기능을 쓴 사람. */
  used: number
  /** 한 번이라도 완료한 사람. */
  completed: number
  /** 활동한 날이 이틀 이상인 사람. */
  returned: number
  /** 기능별로 한 번이라도 쓴 사람 수. */
  featureUsers: Record<AttributionFeature, number>
  /** 활동 원장 건수 합계. */
  activities: number
  lastActivityAt: string | null
}

export type CampaignTrend = {
  /** KST 날짜(YYYY-MM-DD), 오래된 날부터. */
  days: string[]
  series: Array<{
    key: string
    channel: string
  source: string
  medium: string | null
    campaign: string | null
    /** 그날 가입한 사람. */
    signups: number[]
    /** 그날 한 번이라도 활동한 사람. */
    active: number[]
  }>
}

export type SignupAttributionView =
  | { status: 'unavailable'; reason: string; rows: []; campaigns: []; total: 0; attributed: 0; trend: null }
  | {
      status: 'ready'
      rows: SignupAttributionRow[]
      campaigns: CampaignSummary[]
      total: number
      attributed: number
      trend: CampaignTrend
    }

/** Airbridge가 설치 출처를 특정하지 못했을 때 붙이는 값. 광고가 아니었다는 증거는 아니다. */
export const UNATTRIBUTED_CHANNEL = 'unattributed'

const KST = 9 * 60 * 60 * 1000
const DAY = 24 * 60 * 60 * 1000

const text = (value: unknown): string | null =>
  typeof value === 'string' && value.trim() ? value.trim() : null

const kstDay = (value: string | null): string | null => {
  if (!value) return null
  const time = new Date(value).getTime()
  return Number.isNaN(time) ? null : new Date(time + KST).toISOString().slice(0, 10)
}

const isFeature = (value: string | null): value is AttributionFeature =>
  value === 'coaching' || value === 'reading' || value === 'challenge'

export function hasAttributedChannel(channel: string): boolean {
  return channel !== UNATTRIBUTED_CHANNEL
}

/**
 * Meta 광고 측정 데이터(AMM·Install Referrer)로 귀속된 채널. Meta 약관상 이 측정 데이터를 개인과 연결하면 안 되므로
 * 배우 가명과 함께 보이는 곳에는 캠페인·광고 세트·소재 이름을 내보내지 않고 묶음 숫자로만 쓴다.
 * restricted 는 iOS 에서 Meta 귀속이 가려져 들어오는 값이라 같이 막는다.
 */
const META_CHANNELS = new Set(['facebook.business', 'facebook', 'instagram', 'meta', 'restricted'])
export function isMetaMeasuredChannel(source: string, channel: string): boolean {
  return source === 'airbridge' && META_CHANNELS.has(channel.trim().toLowerCase())
}

const emptyFeatures = (): Record<AttributionFeature, number> => ({ coaching: 0, reading: 0, challenge: 0 })

const later = (a: string | null, b: string | null) => (!a ? b : !b ? a : a > b ? a : b)
const earlier = (a: string | null, b: string | null) => (!a ? b : !b ? a : a < b ? a : b)

export function deriveSignupAttributions(
  core: unknown,
  options: { asOfMs?: number; trendDays?: number } = {},
): SignupAttributionView {
  const record = core && typeof core === 'object' ? (core as Record<string, unknown>) : null
  if (!record || !Array.isArray(record.signup_attributions)) {
    return {
      status: 'unavailable',
      reason: record ? '운영 API가 signup_attributions를 주지 않았다(서버 배포 전일 수 있음)' : '운영 DB 데이터를 읽지 못했다',
      rows: [],
      campaigns: [],
      total: 0,
      attributed: 0,
      trend: null,
    }
  }

  type Usage = {
    count: number
    completed: number
    days: Set<string>
    features: Set<string>
    featureCounts: Record<AttributionFeature, number>
    first: string | null
    last: string | null
  }
  const isCompleted = buildActivityCompletion(record)
  const usage = new Map<string, Usage>()
  for (const activity of Array.isArray(record.activity_rows) ? record.activity_rows : []) {
    const item = activity && typeof activity === 'object' ? (activity as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (!item || !actor) continue
    const entry = usage.get(actor) ?? {
      count: 0,
      completed: 0,
      days: new Set<string>(),
      features: new Set<string>(),
      featureCounts: emptyFeatures(),
      first: null,
      last: null,
    }
    entry.count += 1
    if (isCompleted(item)) entry.completed += 1
    const feature = text(item.feature)
    if (feature) entry.features.add(feature)
    if (isFeature(feature)) entry.featureCounts[feature] += 1
    const createdAt = text(item.created_at)
    const day = kstDay(createdAt)
    if (day) {
      entry.days.add(day)
      entry.first = earlier(entry.first, createdAt)
      entry.last = later(entry.last, createdAt)
    }
    usage.set(actor, entry)
  }

  const rows: SignupAttributionRow[] = []
  const activeDaysByActor = new Map<string, Set<string>>()
  for (const raw of record.signup_attributions) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    const channel = text(item?.channel)
    if (!item || !actor || !channel) continue
    const source = text(item.source) ?? 'airbridge'
    const medium = text(item.medium)
    const used = usage.get(actor)
    const activities = used?.count ?? 0
    const completed = used?.completed ?? 0
    const activeDays = used?.days.size ?? 0
    const stage: ProgressStage =
      activeDays >= 2 ? 'returned' : completed > 0 ? 'completed' : activities > 0 ? 'started' : 'signup'
    if (used) activeDaysByActor.set(actor, used.days)
    rows.push({
      actor,
      signupAt: text(item.signup_at),
      platform: text(item.platform) ?? '—',
      channel,
      source,
      medium,
      campaign: text(item.campaign),
      adGroup: text(item.ad_group),
      adCreative: text(item.ad_creative),
      activities,
      completed,
      activeDays,
      featureCounts: used ? { ...used.featureCounts } : emptyFeatures(),
      features: used ? [...used.features].sort() : [],
      firstActivityAt: used?.first ?? null,
      lastActivityAt: used?.last ?? null,
      stage,
    })
  }

  const campaignKey = (row: { source: string; medium: string | null; channel: string; campaign: string | null }) => JSON.stringify([row.source, row.channel, row.medium, row.campaign])
  const byCampaign = new Map<string, CampaignSummary>()
  for (const row of rows) {
    const key = campaignKey(row)
    const summary = byCampaign.get(key) ?? {
      key,
      channel: row.channel,
      source: row.source,
      medium: row.medium,
      campaign: row.campaign,
      signups: 0,
      used: 0,
      completed: 0,
      returned: 0,
      featureUsers: emptyFeatures(),
      activities: 0,
      lastActivityAt: null,
    }
    summary.signups += 1
    if (row.activities > 0) summary.used += 1
    if (row.completed > 0) summary.completed += 1
    if (row.activeDays >= 2) summary.returned += 1
    for (const feature of ATTRIBUTION_FEATURES) if (row.featureCounts[feature] > 0) summary.featureUsers[feature] += 1
    summary.activities += row.activities
    summary.lastActivityAt = later(summary.lastActivityAt, row.lastActivityAt)
    byCampaign.set(key, summary)
  }
  const campaigns = [...byCampaign.values()].sort(
    (a, b) =>
      Number(hasAttributedChannel(b.channel)) - Number(hasAttributedChannel(a.channel)) ||
      b.signups - a.signups ||
      (a.campaign ?? '').localeCompare(b.campaign ?? '', 'ko'),
  )

  // 최근 N일 캠페인별 일별 가입·활동한 사람.
  const trendDays = Math.max(1, options.trendDays ?? 14)
  const today = new Date((options.asOfMs ?? Date.now()) + KST).toISOString().slice(0, 10)
  const todayMs = new Date(`${today}T00:00:00Z`).getTime()
  const days = Array.from({ length: trendDays }, (_, i) =>
    new Date(todayMs - (trendDays - 1 - i) * DAY).toISOString().slice(0, 10),
  )
  const dayIndex = new Map(days.map((day, i) => [day, i]))
  const series = campaigns.map((summary) => {
    const signups = days.map(() => 0)
    const active = days.map(() => 0)
    for (const row of rows) {
      if (campaignKey(row) !== summary.key) continue
      const signupIndex = dayIndex.get(kstDay(row.signupAt) ?? '')
      if (signupIndex !== undefined) signups[signupIndex] += 1
      for (const day of activeDaysByActor.get(row.actor) ?? []) {
        const index = dayIndex.get(day)
        if (index !== undefined) active[index] += 1
      }
    }
    return { key: summary.key, source: summary.source, medium: summary.medium, channel: summary.channel, campaign: summary.campaign, signups, active }
  })

  return {
    status: 'ready',
    rows,
    campaigns,
    total: rows.length,
    attributed: rows.filter((row) => row.source === 'web_utm' || hasAttributedChannel(row.channel)).length,
    trend: { days, series },
  }
}
