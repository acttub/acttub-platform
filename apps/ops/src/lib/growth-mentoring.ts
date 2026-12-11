/**
 * 그로스 멘토링 기준선 — 지정한 가입 기간(KST 날짜, 양끝 포함)의 코호트를 멘토님 질문 순서로 정리한다.
 * ① 유입: Meta 광고별 성과(기간과 집행 기간이 겹치는 광고) · 가입 귀속별 이후 행동
 * ② Activation: 가입 → 종합 첫 이용 → 영상 업로드 → 코칭 시작·완료 → 하나라도 완료 (플랫폼별 · 주별 코호트)
 * ③ Retention(종합): 2회·3회 이상 · 다른 날 재이용 · 첫 완료 후 N일 안 재이용(관찰 기간이 찬 사람만)
 * ④ 누가 다시 오나: 가입 때 고른 연기 경력·목표·방향별로 같은 단계를 센다(signup_rows 의 experience·goal·directions).
 * 단계는 포함 관계가 아니므로(리딩은 영상 없이 끝난다) 모두 가입 대비로 센다. 정의는 growth-funnel 과 같다.
 */
import { buildActivityCompletion } from './activity-completion'
import { type AttributionCoverage, addCoverage, classifyCoverage, emptyCoverage } from './attribution-coverage'
import {
  GROWTH_PLATFORMS,
  SOURCE_UNATTRIBUTED,
  SOURCE_UNKNOWN,
  attributionSourceLabel,
  growthPlatform,
  type GrowthPlatform,
} from './growth-funnel'

export const MENTORING_DEFAULT_FROM = '2026-09-14'
export type MentoringStep =
  | 'signup' | 'started' | 'uploaded' | 'coachStarted' | 'coachCompleted' | 'completed' | 'repeated2' | 'repeated3' | 'returned'
export const MENTORING_STEPS: MentoringStep[] = [
  'signup', 'started', 'uploaded', 'coachStarted', 'coachCompleted', 'completed', 'repeated2', 'repeated3', 'returned',
]
export const MENTORING_STEP_LABELS: Record<MentoringStep, string> = {
  signup: '가입',
  started: '종합 첫 이용',
  uploaded: '영상 업로드',
  coachStarted: '코칭 시작',
  coachCompleted: '코칭 완료',
  completed: '종합 완료',
  repeated2: '종합 2회 이상',
  repeated3: '종합 3회 이상',
  returned: '종합 다른 날 재이용',
}
export const FEATURE_LABELS: Record<string, string> = { reading: '리딩', coaching: '코칭', challenge: '챌린지' }
export const RETENTION_DAYS = [7, 14] as const

/** 가입 화면(A0.2) 선택지 그대로 — acttub-platform ProfileLabels 와 같은 말. 순서도 화면 순서. */
export const EXPERIENCE_LABELS: Record<string, string> = {
  before_start: '입문 전', exam_prep: '입시생', under_1y: '1년 미만', y1_to_3: '1–3년', y3_to_5: '3–5년', over_5y: '5년 이상',
}
export const GOAL_LABELS: Record<string, string> = { hobby: '취미', audition: '공연·오디션', professional: '전문 배우' }
export const DIRECTION_LABELS: Record<string, string> = { media: '매체', stage: '무대' }
/** 프로필 행이 없는 가입(게스트 등)과, 프로필은 있는데 그 칸만 비어 있는 가입을 구분한다. */
export const PROFILE_NONE = '프로필 없음'
export const PROFILE_BLANK = '고르지 않음'

export type MentoringRow = { key: string; counts: Record<MentoringStep, number> }
export type MentoringWeek = MentoringRow & { start: string; end: string; partial: boolean }
export type MentoringRetention = { days: number; eligible: number; repeated: number; laterDay: number; completers: number }
export type MentoringAdRow = {
  id: string; name: string; campaign: string; destination: '앱 설치' | '웹 방문'; status: string
  start: string | null; end: string | null
  spend: number; impressions: number; clicks: number; landing: number; installs: number
  ctr: number | null; cpc: number | null; cpi: number | null
}
export type MentoringAds =
  | { status: 'unavailable'; reason: string }
  | {
      status: 'ready'; account: string | null; rows: MentoringAdRow[]
      totals: Array<{ destination: '앱 설치' | '웹 방문'; ads: number; spend: number; impressions: number; clicks: number; landing: number; installs: number }>
    }
export type MentoringReport =
  | { status: 'unavailable'; reason: string }
  | {
      status: 'ready'; from: string; to: string; asOfDay: string
      total: MentoringRow; byPlatform: MentoringRow[]; weekly: MentoringWeek[]
      firstFeature: Array<{ feature: string; users: number }>
      repeatMix: Array<{ label: string; users: number }>
      retention: MentoringRetention[]
      coverage: AttributionCoverage
      bySourceCampaign: Array<MentoringRow & { source: string; campaign: string | null; platform: GrowthPlatform }>
      profile: MentoringProfile
    }
/** 가입 프로필별 행. 서버가 아직 프로필 칸을 주지 않으면 0명이 아니라 unavailable. */
export type MentoringProfile =
  | { status: 'unavailable'; reason: string }
  | { status: 'ready'; withProfile: number; experience: MentoringRow[]; goal: MentoringRow[]; direction: MentoringRow[] }

const KST = 9 * 60 * 60 * 1000
const DAY = 24 * 60 * 60 * 1000
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/
const text = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)
const num = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) ? v : Number(v) || 0)
const ms = (v: unknown): number => new Date(text(v) ?? '').getTime()
export const kstDay = (v: unknown): string | null => {
  const t = ms(v)
  return Number.isNaN(t) ? null : new Date(t + KST).toISOString().slice(0, 10)
}
const addDays = (day: string, n: number) => new Date(new Date(`${day}T00:00:00Z`).getTime() + n * DAY).toISOString().slice(0, 10)
const mondayOf = (day: string) => {
  const dow = new Date(`${day}T00:00:00Z`).getUTCDay() // 0=일
  return addDays(day, -((dow + 6) % 7))
}
const validDay = (v: string | null | undefined): string | null =>
  v && DATE_RE.test(v) && !Number.isNaN(new Date(`${v}T00:00:00Z`).getTime()) ? v : null

/** 주소 ?from=YYYY-MM-DD&to=YYYY-MM-DD. 비거나 틀리면 9/14 ~ 오늘(KST). 미래는 오늘로 자르고, 뒤집히면 바로잡는다. */
export function parseMentoringRange(from: string | null | undefined, to: string | null | undefined, asOfMs: number) {
  const today = new Date(asOfMs + KST).toISOString().slice(0, 10)
  let f = validDay(from) ?? MENTORING_DEFAULT_FROM
  let t = validDay(to) ?? today
  if (f > t) [f, t] = [t, f]
  if (t > today) t = today
  if (f > today) f = today
  return { from: f, to: t, today }
}

const emptyCounts = (): Record<MentoringStep, number> => ({
  signup: 0, started: 0, uploaded: 0, coachStarted: 0, coachCompleted: 0, completed: 0, repeated2: 0, repeated3: 0, returned: 0,
})

export function deriveMentoringReport(
  core: unknown,
  options: { from: string; to: string; asOfMs: number },
): MentoringReport {
  const record = core && typeof core === 'object' ? (core as Record<string, unknown>) : null
  if (!record) return { status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다' }
  if (!Array.isArray(record.signup_rows)) return { status: 'unavailable', reason: '운영 API가 signup_rows를 주지 않았다' }
  if (!Array.isArray(record.activity_rows)) return { status: 'unavailable', reason: '운영 API가 activity_rows를 주지 않았다' }
  const { from, to, asOfMs } = options
  const asOfDay = new Date(asOfMs + KST).toISOString().slice(0, 10)
  const isCompleted = buildActivityCompletion(record)

  const activities = new Map<string, Record<string, unknown>[]>()
  for (const raw of record.activity_rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (item && actor) activities.set(actor, [...(activities.get(actor) ?? []), item])
  }
  const attributionByActor = new Map<string, Record<string, unknown>>()
  for (const raw of Array.isArray(record.signup_attributions) ? (record.signup_attributions as unknown[]) : []) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (item && actor && text(item.channel) && !attributionByActor.has(actor)) attributionByActor.set(actor, item)
  }

  const total: MentoringRow = { key: '전체', counts: emptyCounts() }
  const platforms = new Map<GrowthPlatform, MentoringRow>(GROWTH_PLATFORMS.map((p) => [p, { key: p, counts: emptyCounts() }]))
  const weeks = new Map<string, MentoringWeek>()
  const firstFeature = new Map<string, number>()
  const repeatMix = new Map<string, number>()
  const retention = RETENTION_DAYS.map((days) => ({ days, eligible: 0, repeated: 0, laterDay: 0, completers: 0 }))
  const coverage = emptyCoverage()
  const sourceCampaign = new Map<string, MentoringRow & { source: string; campaign: string | null; platform: GrowthPlatform }>()
  const add = (row: MentoringRow, steps: MentoringStep[]) => { for (const s of steps) row.counts[s] += 1 }
  const seen = new Set<string>()
  // 구버전 서버는 signup_rows 에 프로필 칸이 아예 없다. 한 행이라도 칸이 있으면 새 서버로 본다.
  const profileReady = record.signup_rows.some((r) => r && typeof r === 'object' && 'experience' in (r as object))
  const byExperience = new Map<string, MentoringRow>()
  const byGoal = new Map<string, MentoringRow>()
  const byDirection = new Map<string, MentoringRow>()
  let withProfile = 0
  const addTo = (m: Map<string, MentoringRow>, key: string, steps: MentoringStep[]) => {
    const row = m.get(key) ?? { key, counts: emptyCounts() }
    add(row, steps)
    m.set(key, row)
  }

  for (const raw of record.signup_rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    const signupMs = ms(item?.signup_at)
    const signupDay = kstDay(item?.signup_at)
    if (!item || !actor || !signupDay || seen.has(actor)) continue
    if (signupDay < from || signupDay > to || signupMs > asOfMs) continue
    seen.add(actor)

    // 가입 이전·기준 시각 이후 활동은 이번 가입의 성과에 섞지 않는다.
    const use = (activities.get(actor) ?? [])
      .filter((a) => { const t = ms(a.created_at); return Number.isFinite(t) && t >= signupMs && t <= asOfMs })
      .sort((a, b) => ms(a.created_at) - ms(b.created_at))
    const coaching = use.filter((a) => a.feature === 'coaching')
    const uploadMs = ms(item.first_upload_at)
    const steps: MentoringStep[] = ['signup']
    if (use.length) steps.push('started')
    if ((Number.isFinite(uploadMs) && uploadMs >= signupMs && uploadMs <= asOfMs) || use.some((a) => a.feature === 'challenge')) steps.push('uploaded')
    if (coaching.length) steps.push('coachStarted')
    if (coaching.some(isCompleted)) steps.push('coachCompleted')
    if (use.some(isCompleted)) steps.push('completed')
    if (use.length >= 2) steps.push('repeated2')
    if (use.length >= 3) steps.push('repeated3')
    if (new Set(use.map((a) => kstDay(a.created_at))).size >= 2) steps.push('returned')

    const platform = growthPlatform(text(item.device), text(item.platform))
    add(total, steps)
    add(platforms.get(platform)!, steps)
    const weekStart = mondayOf(signupDay)
    const fullEnd = addDays(weekStart, 6)
    const week = weeks.get(weekStart) ?? {
      key: weekStart, start: weekStart < from ? from : weekStart, end: fullEnd > to ? to : fullEnd,
      partial: weekStart < from || fullEnd > to || fullEnd > asOfDay, counts: emptyCounts(),
    }
    add(week, steps)
    weeks.set(weekStart, week)

    if (use.length) {
      const f = text(use[0].feature) ?? '기타'
      firstFeature.set(f, (firstFeature.get(f) ?? 0) + 1)
    }
    if (use.length >= 2) {
      const label = [...new Set(use.map((a) => text(a.feature) ?? '기타'))]
        .sort((a, b) => Object.keys(FEATURE_LABELS).indexOf(a) - Object.keys(FEATURE_LABELS).indexOf(b))
        .map((f) => FEATURE_LABELS[f] ?? f).join('+')
      repeatMix.set(label, (repeatMix.get(label) ?? 0) + 1)
    }
    const firstDone = use.find(isCompleted)
    if (firstDone) {
      const doneMs = ms(firstDone.created_at)
      const doneDay = kstDay(firstDone.created_at)!
      for (const r of retention) {
        r.completers += 1
        if (doneMs + r.days * DAY > asOfMs) continue // 아직 N일이 안 지났으면 분모에서 뺀다
        r.eligible += 1
        const within = use.filter((a) => a !== firstDone && ms(a.created_at) >= doneMs && ms(a.created_at) <= doneMs + r.days * DAY)
        if (within.length) r.repeated += 1
        if (within.some((a) => (kstDay(a.created_at) ?? '') > doneDay)) r.laterDay += 1
      }
    }

    if (profileReady) {
      const p = profileOf(item)
      if (p.hasProfile) withProfile += 1
      addTo(byExperience, p.experience, steps)
      addTo(byGoal, p.goal, steps)
      addTo(byDirection, p.direction, steps)
    }

    const attribution = attributionByActor.get(actor)
    const source = attribution ? attributionSourceLabel(attribution) : SOURCE_UNKNOWN
    const campaign = attribution ? text(attribution.campaign) : null
    addCoverage(coverage, classifyCoverage(item, attribution, platform !== '웹'), !!attribution && source !== SOURCE_UNATTRIBUTED)
    const key = JSON.stringify([source, campaign, platform])
    const sc = sourceCampaign.get(key) ?? { key, source, campaign, platform, counts: emptyCounts() }
    add(sc, steps)
    sourceCampaign.set(key, sc)
  }

  const order = (s: string) => (s === SOURCE_UNKNOWN ? 2 : s === SOURCE_UNATTRIBUTED ? 1 : 0)
  return {
    status: 'ready', from, to, asOfDay, total,
    byPlatform: GROWTH_PLATFORMS.map((p) => platforms.get(p)!),
    weekly: [...weeks.values()].sort((a, b) => a.key.localeCompare(b.key)),
    firstFeature: [...firstFeature.entries()].map(([feature, users]) => ({ feature: FEATURE_LABELS[feature] ?? feature, users })).sort((a, b) => b.users - a.users),
    repeatMix: [...repeatMix.entries()].map(([label, users]) => ({ label, users })).sort((a, b) => b.users - a.users || a.label.localeCompare(b.label, 'ko')),
    retention,
    coverage,
    bySourceCampaign: [...sourceCampaign.values()].sort((a, b) =>
      order(a.source) - order(b.source) || a.source.localeCompare(b.source, 'ko') || (a.campaign ?? '').localeCompare(b.campaign ?? '', 'ko') ||
      GROWTH_PLATFORMS.indexOf(a.platform) - GROWTH_PLATFORMS.indexOf(b.platform)),
    profile: profileReady
      ? {
          status: 'ready', withProfile,
          experience: orderProfileRows(byExperience, Object.values(EXPERIENCE_LABELS)),
          goal: orderProfileRows(byGoal, Object.values(GOAL_LABELS)),
          direction: orderProfileRows(byDirection, ['매체', '무대', '매체+무대']),
        }
      : { status: 'unavailable', reason: '운영 API가 아직 가입 프로필(연기 경력·목표·방향)을 주지 않는다' },
  }
}

/**
 * 가입 행 하나의 프로필 칸을 화면 말로. experience 가 null 이고 directions 가 비면 프로필 행이 없는 가입(게스트 등)이다.
 * 방향은 여러 개를 고를 수 있어 조합 하나를 한 묶음으로 센다 — 그래야 묶음 합이 가입 수와 같다.
 */
function profileOf(item: Record<string, unknown>) {
  const exp = text(item.experience)
  const goal = text(item.goal)
  const dirs = Array.isArray(item.directions) ? item.directions.map(text).filter((d): d is string => !!d) : []
  const hasProfile = !!(exp || goal || dirs.length)
  const blank = hasProfile ? PROFILE_BLANK : PROFILE_NONE
  const order = Object.keys(DIRECTION_LABELS)
  const dirLabel = [...new Set(dirs)]
    .sort((a, b) => (order.indexOf(a) < 0 ? 99 : order.indexOf(a)) - (order.indexOf(b) < 0 ? 99 : order.indexOf(b)))
    .map((d) => DIRECTION_LABELS[d] ?? d).join('+')
  return {
    hasProfile,
    experience: exp ? (EXPERIENCE_LABELS[exp] ?? exp) : blank,
    goal: goal ? (GOAL_LABELS[goal] ?? goal) : blank,
    direction: dirLabel || blank,
  }
}

/** 화면 선택지 순서 → 모르는 값 → 고르지 않음 → 프로필 없음. 가입이 0인 선택지는 뺀다. */
function orderProfileRows(m: Map<string, MentoringRow>, known: string[]): MentoringRow[] {
  const rank = (k: string) => {
    if (k === PROFILE_NONE) return 1e4 + 1
    if (k === PROFILE_BLANK) return 1e4
    const i = known.indexOf(k)
    return i < 0 ? 1e3 : i
  }
  return [...m.values()].filter((r) => r.counts.signup > 0).sort((a, b) => rank(a.key) - rank(b.key) || a.key.localeCompare(b.key, 'ko'))
}

/**
 * Meta 광고별 성과. 수집본 값은 광고마다 집행 전체 기간 합계라 날짜로 자를 수 없다.
 * 그래서 집행 기간이 선택 기간과 겹치는 광고만 고르고, 화면에 "광고 전체 기간 합계"라고 밝힌다.
 */
export function deriveMentoringAds(ads: unknown, range: { from: string; to: string }): MentoringAds {
  const data = ads && typeof ads === 'object' ? (ads as Record<string, unknown>) : null
  if (!data || !Array.isArray(data.ads)) return { status: 'unavailable', reason: 'Meta 광고 수집본이 없다' }
  const rows: MentoringAdRow[] = []
  for (const raw of data.ads as unknown[]) {
    const a = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    if (!a) continue
    const start = kstDay(a.start_time) ?? kstDay(a.created_time)
    const end = kstDay(a.end_time)
    if (!start || start > range.to || (end && end < range.from)) continue
    const spend = num(a.spend), impressions = num(a.impressions), clicks = num(a.link_clicks), installs = num(a.app_installs)
    if (spend <= 0 && impressions <= 0) continue
    rows.push({
      id: text(a.ad_id) ?? '',
      name: (text(a.ad_name) ?? '이름 없음').split('\n')[0],
      campaign: (text(a.campaign_name) ?? '').split('\n')[0],
      destination: a.destination_type === 'APP' ? '앱 설치' : '웹 방문',
      status: text(a.effective_status) ?? '',
      start, end, spend, impressions, clicks, landing: num(a.landing_page_views), installs,
      ctr: impressions > 0 ? clicks / impressions : null,
      cpc: clicks > 0 ? spend / clicks : null,
      cpi: installs > 0 ? spend / installs : null,
    })
  }
  rows.sort((a, b) => (a.destination === b.destination ? 0 : a.destination === '앱 설치' ? -1 : 1) || (a.start ?? '').localeCompare(b.start ?? ''))
  const totals = (['앱 설치', '웹 방문'] as const).map((destination) => {
    const list = rows.filter((r) => r.destination === destination)
    return {
      destination, ads: list.length,
      spend: list.reduce((s, r) => s + r.spend, 0), impressions: list.reduce((s, r) => s + r.impressions, 0),
      clicks: list.reduce((s, r) => s + r.clicks, 0), landing: list.reduce((s, r) => s + r.landing, 0),
      installs: list.reduce((s, r) => s + r.installs, 0),
    }
  })
  const account = data.account && typeof data.account === 'object' ? text((data.account as Record<string, unknown>).name) : null
  return { status: 'ready', account, rows, totals }
}
