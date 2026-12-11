/** 같은 기간 가입 코호트의 플랫폼·출처·캠페인별 도달률. 단계는 포함 관계가 아니므로 가입 대비로 센다. */
import { buildActivityCompletion } from './activity-completion'
import { type AttributionCoverage, type MissingDay, addCoverage, addMissingDay, classifyCoverage, emptyCoverage, sortedMissingDays } from './attribution-coverage'

export type GrowthPlatform = 'iOS' | 'Android' | '웹'
export const GROWTH_PLATFORMS: GrowthPlatform[] = ['iOS', 'Android', '웹']
export type GrowthStep = 'signup' | 'started' | 'uploaded' | 'completed' | 'repeated' | 'returned'
export const GROWTH_STEPS: GrowthStep[] = ['signup', 'started', 'uploaded', 'completed', 'repeated', 'returned']
export const GROWTH_STEP_LABELS: Record<GrowthStep, string> = {
  signup: '가입', started: '종합 첫 이용', uploaded: '영상 업로드', completed: '종합 완료', repeated: '종합 2회+', returned: '종합 다른 날 재이용',
}
export type GrowthPeriod = 7 | 14 | 30 | 'all'
export const GROWTH_PERIODS: GrowthPeriod[] = [7, 14, 30, 'all']
export const SOURCE_UNATTRIBUTED = '미귀속 (Airbridge unattributed)'
export const SOURCE_UNKNOWN = '출처 기록 없음'
export type GrowthRow = { key: string; counts: Record<GrowthStep, number> }
export type GrowthFunnel =
  | { status: 'unavailable'; reason: string }
  | {
      status: 'ready'; period: GrowthPeriod; since: string | null; total: GrowthRow; byPlatform: GrowthRow[]; bySource: GrowthRow[]
      attributionAvailable: boolean
      coverage: AttributionCoverage
      /** 새 앱 가입의 일별 진짜 누락(KST 가입일). */
      missingByDay: MissingDay[]
      bySourcePlatform: Array<GrowthRow & { source: string; platform: GrowthPlatform }>
      byCampaignPlatform: Array<GrowthRow & { source: string; campaign: string | null; platform: GrowthPlatform }>
    }
const KST = 9 * 60 * 60 * 1000
const DAY = 24 * 60 * 60 * 1000
const text = (v: unknown): string | null => typeof v === 'string' && v.trim() ? v.trim() : null
const kstDay = (v: string | null): string | null => {
  if (!v) return null
  const time = new Date(v).getTime()
  return Number.isNaN(time) ? null : new Date(time + KST).toISOString().slice(0, 10)
}
/** UTM 자기보고와 설치 귀속은 같은 광고 성과로 합치지 않는다. */
export function attributionSourceLabel(item: Record<string, unknown>): string {
  const channel = text(item.channel)
  if (!channel) return SOURCE_UNKNOWN
  if (item.source === 'web_utm') return `웹 UTM · ${channel}${text(item.medium) ? ` / ${text(item.medium)}` : ''}`
  return channel === 'unattributed' ? SOURCE_UNATTRIBUTED : channel
}
export function parseGrowthPeriod(value: string | null | undefined): GrowthPeriod {
  if (value === 'all') return 'all'
  const n = Number(value)
  return n === 7 || n === 14 || n === 30 ? n : 30
}
export function growthPlatform(device: string | null, platform: string | null): GrowthPlatform {
  if (device === 'iOS 앱') return 'iOS'
  if (device === '안드로이드 앱') return 'Android'
  if (platform === '앱') return device?.includes('iOS') ? 'iOS' : 'Android'
  return '웹'
}
const emptyCounts = (): Record<GrowthStep, number> => ({ signup: 0, started: 0, uploaded: 0, completed: 0, repeated: 0, returned: 0 })
export function deriveGrowthFunnel(core: unknown, options: { asOfMs?: number; period?: GrowthPeriod } = {}): GrowthFunnel {
  const record = core && typeof core === 'object' ? core as Record<string, unknown> : null
  if (!record) return { status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다' }
  if (!Array.isArray(record.signup_rows)) return { status: 'unavailable', reason: '운영 API가 signup_rows를 주지 않았다(서버 배포 전일 수 있음)' }
  if (!Array.isArray(record.activity_rows)) return { status: 'unavailable', reason: '운영 API가 activity_rows를 주지 않았다' }
  const period = options.period ?? 30
  const asOfMs = options.asOfMs ?? Date.now()
  const today = new Date(asOfMs + KST).toISOString().slice(0, 10)
  const since = period === 'all' ? null : new Date(new Date(`${today}T00:00:00Z`).getTime() - (period - 1) * DAY).toISOString().slice(0, 10)
  const isCompleted = buildActivityCompletion(record)
  // 가입 이전·미래 활동은 이번 가입의 성과에 섞지 않는다. ops 원장은 시각을 시간/분 단위로 익명화한다.
  const activities = new Map<string, Record<string, unknown>[]>()
  for (const raw of record.activity_rows) {
    const item = raw && typeof raw === 'object' ? raw as Record<string, unknown> : null
    const actor = text(item?.actor)
    if (item && actor) activities.set(actor, [...(activities.get(actor) ?? []), item])
  }
  const attributionAvailable = Array.isArray(record.signup_attributions)
  const attributionByActor = new Map<string, Record<string, unknown>>()
  for (const raw of attributionAvailable ? record.signup_attributions as unknown[] : []) {
    const item = raw && typeof raw === 'object' ? raw as Record<string, unknown> : null
    const actor = text(item?.actor)
    if (item && actor && text(item.channel) && !attributionByActor.has(actor)) attributionByActor.set(actor, item)
  }
  const coverage = emptyCoverage()
  const missingDays = new Map<string, MissingDay>()
  const total: GrowthRow = { key: '전체', counts: emptyCounts() }
  const platforms = new Map<GrowthPlatform, GrowthRow>(GROWTH_PLATFORMS.map(p => [p, { key: p, counts: emptyCounts() }]))
  const sources = new Map<string, GrowthRow>()
  const sourcePlatforms = new Map<string, GrowthRow & { source: string; platform: GrowthPlatform }>()
  const campaignPlatforms = new Map<string, GrowthRow & { source: string; campaign: string | null; platform: GrowthPlatform }>()
  const add = (row: GrowthRow, steps: GrowthStep[]) => { for (const step of steps) row.counts[step] += 1 }
  const seen = new Set<string>()
  for (const raw of record.signup_rows) {
    const item = raw && typeof raw === 'object' ? raw as Record<string, unknown> : null
    const actor = text(item?.actor)
    const signupAt = text(item?.signup_at)
    const signupDay = kstDay(signupAt)
    if (!item || !actor || !signupDay || seen.has(actor)) continue
    if ((since && signupDay < since) || signupDay > today || new Date(signupAt!).getTime() > asOfMs) continue
    seen.add(actor)
    const use = (activities.get(actor) ?? []).filter(a => {
      const ms = new Date(text(a.created_at) ?? '').getTime()
      return Number.isFinite(ms) && ms >= new Date(signupAt!).getTime() && ms <= asOfMs
    })
    const useDays = new Set(use.map(a => kstDay(text(a.created_at))).filter(Boolean))
    const uploadMs = new Date(text(item.first_upload_at) ?? '').getTime()
    const steps: GrowthStep[] = ['signup']
    if (use.length) steps.push('started')
    if ((Number.isFinite(uploadMs) && uploadMs >= new Date(signupAt!).getTime() && uploadMs <= asOfMs) || use.some(a => a.feature === 'challenge')) steps.push('uploaded')
    if (use.some(isCompleted)) steps.push('completed')
    if (use.length >= 2) steps.push('repeated')
    if (useDays.size >= 2) steps.push('returned')
    const platform = growthPlatform(text(item.device), text(item.platform))
    const attribution = attributionByActor.get(actor)
    const source = attribution ? attributionSourceLabel(attribution) : SOURCE_UNKNOWN
    const campaign = attribution ? text(attribution.campaign) : null
    const result = classifyCoverage(item, attribution, platform !== '웹')
    addCoverage(coverage, result, !!attribution && source !== SOURCE_UNATTRIBUTED)
    addMissingDay(missingDays, signupDay, result.bucket, platform !== '웹')
    add(total, steps); add(platforms.get(platform)!, steps)
    const sr = sources.get(source) ?? { key: source, counts: emptyCounts() }
    add(sr, steps); sources.set(source, sr)
    const spKey = JSON.stringify([source, platform])
    const sp = sourcePlatforms.get(spKey) ?? { key: spKey, source, platform, counts: emptyCounts() }
    add(sp, steps); sourcePlatforms.set(spKey, sp)
    const cpKey = JSON.stringify([source, campaign, platform])
    const cp = campaignPlatforms.get(cpKey) ?? { key: cpKey, source, campaign, platform, counts: emptyCounts() }
    add(cp, steps); campaignPlatforms.set(cpKey, cp)
  }
  const order = (key: string) => key === SOURCE_UNKNOWN ? 2 : key === SOURCE_UNATTRIBUTED ? 1 : 0
  const bySource = [...sources.values()].sort((a,b) => order(a.key)-order(b.key) || b.counts.signup-a.counts.signup || a.key.localeCompare(b.key,'ko'))
  const sortSourcePlatform = (a: {source:string;platform:GrowthPlatform}, b: {source:string;platform:GrowthPlatform}) => order(a.source)-order(b.source) || a.source.localeCompare(b.source,'ko') || GROWTH_PLATFORMS.indexOf(a.platform)-GROWTH_PLATFORMS.indexOf(b.platform)
  return { status: 'ready', period, since, total, byPlatform: GROWTH_PLATFORMS.map(p=>platforms.get(p)!), bySource, attributionAvailable, coverage, missingByDay: sortedMissingDays(missingDays),
    bySourcePlatform: [...sourcePlatforms.values()].sort(sortSourcePlatform),
    byCampaignPlatform: [...campaignPlatforms.values()].sort((a,b)=>sortSourcePlatform(a,b) || (a.campaign??'').localeCompare(b.campaign??'','ko')),
  }
}
