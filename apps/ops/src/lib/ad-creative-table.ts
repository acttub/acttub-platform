/**
 * 광고(소재)별 표 — Meta 광고 한 줄에 지출·Meta 설치와 Airbridge 가입 뒤 이용을 나란히 놓는다.
 *
 * 캠페인별 표는 [출처, 채널, 매체, 캠페인]으로만 묶어 같은 캠페인 안 광고(예: 대사분석 릴스 vs 샤갈 대사암기)를
 * 가르지 못한다. 여기서는 Airbridge 의 attributedCampaign = Meta 캠페인 이름, attributedAdCreative = Meta 광고
 * 이름이라는 대응(2026-10-06 실시간 로그 확인)으로 두 쪽을 이름으로 잇는다.
 *
 * - Meta 쪽은 광고 id 가 달라도 캠페인·광고 이름이 같으면 한 줄로 합친다(adCount 로 표시).
 * - Airbridge 가입이 Meta 광고와 이름이 안 맞으면 따로 한 줄을 만든다 — 조용히 버리지 않는다.
 * - 소재 이름이 없는 가입(iOS restricted 등)은 "소재 미기록"으로 캠페인 단위에 남긴다.
 * - 귀속 데이터가 unavailable 이면 가입 칸은 null(미확인)이지 0이 아니다.
 * - Meta 지출은 광고 전체 기간 누적, 가입은 출처 연결 빌드 이후만 쌓이므로 둘을 나눈 '가입당 지출'은 만들지 않는다.
 */

import {
  ATTRIBUTION_FEATURES,
  type AttributionFeature,
  type SignupAttributionView,
} from './signup-attribution'

export type AdCreativeMeta = {
  adCount: number
  statuses: string[]
  spend: number | null
  spend7d: number | null
  installs: number | null
  /** 귀속 시작일(수집기 ADS_ATTRIBUTION_SINCE) 이후 Meta 설치 — 가입과 같은 기간. 수집기가 안 주면 null. */
  installsSinceAttribution: number | null
  startTime: string | null
}

export type AdCreativeRow = {
  key: string
  campaign: string | null
  /** null = 귀속에 소재 이름이 없음. */
  creative: string | null
  /** 가입 귀속에서 본 광고 세트 이름(중복 없이). */
  adGroups: string[]
  /** 가입 귀속의 출처(airbridge·web_utm). Meta 광고만 있고 가입이 없으면 null. */
  source: string | null
  channel: string | null
  medium: string | null
  meta: AdCreativeMeta | null
  /** 귀속 데이터를 못 읽으면 null(미확인). */
  signups: number | null
  used: number | null
  completed: number | null
  returned: number | null
  featureUsers: Record<AttributionFeature, number> | null
  activities: number | null
  lastActivityAt: string | null
}

export type AdCreativeTable = {
  attributionReady: boolean
  /** 최근 7일 지출이 있거나 귀속 가입이 1명 이상인 줄. */
  current: AdCreativeRow[]
  /** 그 밖의 지난 Meta 광고. */
  past: AdCreativeRow[]
}

const clean = (value: unknown): string | null => {
  if (typeof value !== 'string') return null
  const text = value.replace(/\s+/g, ' ').replace(/^Instagram 게시물:\s*/, '').trim()
  return text ? text : null
}

const num = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

const addNum = (a: number | null, b: number | null) => (a === null ? b : b === null ? a : a + b)

const later = (a: string | null, b: string | null) => (!a ? b : !b ? a : a > b ? a : b)
const earlier = (a: string | null, b: string | null) => (!a ? b : !b ? a : a < b ? a : b)

const metaKey = (campaign: string | null, creative: string | null) => JSON.stringify(['meta', campaign, creative])

export function deriveAdCreativeTable(adsData: unknown, attribution: SignupAttributionView): AdCreativeTable {
  const attributionReady = attribution.status === 'ready'
  const rows = new Map<string, AdCreativeRow>()

  const blank = (key: string, campaign: string | null, creative: string | null): AdCreativeRow => ({
    key,
    campaign,
    creative,
    adGroups: [],
    source: null,
    channel: null,
    medium: null,
    meta: null,
    signups: attributionReady ? 0 : null,
    used: attributionReady ? 0 : null,
    completed: attributionReady ? 0 : null,
    returned: attributionReady ? 0 : null,
    featureUsers: attributionReady ? { coaching: 0, reading: 0, challenge: 0 } : null,
    activities: attributionReady ? 0 : null,
    lastActivityAt: null,
  })

  const ads = adsData && typeof adsData === 'object' && Array.isArray((adsData as any).ads) ? ((adsData as any).ads as any[]) : []
  for (const ad of ads) {
    if (!ad || typeof ad !== 'object') continue
    const campaign = clean(ad.campaign_name)
    const creative = clean(ad.ad_name)
    if (!campaign && !creative) continue
    const key = metaKey(campaign, creative)
    const row = rows.get(key) ?? blank(key, campaign, creative)
    const meta = row.meta ?? { adCount: 0, statuses: [], spend: null, spend7d: null, installs: null, installsSinceAttribution: null, startTime: null }
    meta.adCount += 1
    const status = typeof ad.effective_status === 'string' ? ad.effective_status : null
    if (status && !meta.statuses.includes(status)) meta.statuses.push(status)
    meta.spend = addNum(meta.spend, num(ad.spend))
    meta.spend7d = addNum(meta.spend7d, num(ad.spend_7d))
    meta.installs = addNum(meta.installs, num(ad.app_installs))
    meta.installsSinceAttribution = addNum(meta.installsSinceAttribution, num(ad.app_installs_since_attribution))
    meta.startTime = earlier(meta.startTime, typeof ad.start_time === 'string' ? ad.start_time : null)
    row.meta = meta
    rows.set(key, row)
  }

  if (attribution.status === 'ready') {
    for (const person of attribution.rows) {
      const campaign = clean(person.campaign)
      const creative = clean(person.adCreative)
      const matched = person.source === 'airbridge' && rows.get(metaKey(campaign, creative))?.meta
      const key = matched
        ? metaKey(campaign, creative)
        : JSON.stringify([person.source, person.channel, person.medium, campaign, creative])
      const row = rows.get(key) ?? blank(key, campaign, creative)
      row.source ??= person.source
      row.channel ??= person.channel
      row.medium ??= person.medium
      const group = clean(person.adGroup)
      if (group && !row.adGroups.includes(group)) row.adGroups.push(group)
      row.signups = (row.signups ?? 0) + 1
      if (person.activities > 0) row.used = (row.used ?? 0) + 1
      if (person.completed > 0) row.completed = (row.completed ?? 0) + 1
      if (person.activeDays >= 2) row.returned = (row.returned ?? 0) + 1
      const features = row.featureUsers ?? { coaching: 0, reading: 0, challenge: 0 }
      for (const feature of ATTRIBUTION_FEATURES) if (person.featureCounts[feature] > 0) features[feature] += 1
      row.featureUsers = features
      row.activities = (row.activities ?? 0) + person.activities
      row.lastActivityAt = later(row.lastActivityAt, person.lastActivityAt)
      rows.set(key, row)
    }
  }

  const isCurrent = (row: AdCreativeRow) => (row.meta?.spend7d ?? 0) > 0 || (row.signups ?? 0) > 0
  const order = (a: AdCreativeRow, b: AdCreativeRow) =>
    (b.meta?.spend7d ?? -1) - (a.meta?.spend7d ?? -1) ||
    (b.signups ?? 0) - (a.signups ?? 0) ||
    (b.meta?.spend ?? -1) - (a.meta?.spend ?? -1) ||
    (a.campaign ?? '').localeCompare(b.campaign ?? '', 'ko') ||
    (a.creative ?? '').localeCompare(b.creative ?? '', 'ko')

  const all = [...rows.values()]
  return {
    attributionReady,
    current: all.filter(isCurrent).sort(order),
    past: all.filter((row) => !isCurrent(row)).sort(order),
  }
}
