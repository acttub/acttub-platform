/** 같은 기간에 가입한 사람들이 어디까지 갔는지, 플랫폼·출처·캠페인별로 센다. */
import { coverageOf, missingByDay } from './attribution-coverage'
import { addDays, kstDate } from './days'
import type { Row } from './rows'
import { byPlatform, bySource, noLedger, signups, tally } from './signups'

export const GROWTH_STEP_LABELS = {
  signup: '가입', started: '종합 첫 이용', uploaded: '영상 업로드', completed: '종합 완료', repeated: '종합 2회+', returned: '종합 다른 날 재이용',
}
export const GROWTH_STEPS = Object.keys(GROWTH_STEP_LABELS) as (keyof typeof GROWTH_STEP_LABELS)[]
export const GROWTH_PERIODS = [7, 14, 30, 'all'] as const
export type GrowthPeriod = (typeof GROWTH_PERIODS)[number]

export const parseGrowthPeriod = (value: string | null): GrowthPeriod =>
  value === 'all' ? value : GROWTH_PERIODS.find((period) => period === Number(value)) ?? 30

/** 기간의 첫날. 전체 기간이면 null 이다. */
export const sinceOf = (period: GrowthPeriod, asOfMs: number) => (period === 'all' ? null : addDays(kstDate(asOfMs)!, 1 - period))

export function deriveGrowthFunnel(core: Row | null, { asOfMs = Date.now(), period = 30 }: { asOfMs?: number; period?: GrowthPeriod } = {}) {
  const missing = noLedger(core, ['signup_rows'], '(서버 배포 전일 수 있음)') ?? noLedger(core, ['activity_rows'])
  if (missing) return missing
  const since = sinceOf(period, asOfMs), people = signups(core, { from: since ?? undefined, asOfMs })
  return {
    status: 'ready' as const, since,
    total: { key: '전체', counts: tally(people, GROWTH_STEPS) },
    byPlatform: byPlatform(people, GROWTH_STEPS),
    bySourcePlatform: bySource(people, GROWTH_STEPS, 'source', 'platform'),
    byCampaignPlatform: bySource(people, GROWTH_STEPS, 'source', 'platform', 'campaign'),
    attributionAvailable: Array.isArray(core?.signup_attributions),
    coverage: coverageOf(people),
    missingByDay: missingByDay(people),
  }
}
