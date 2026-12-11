export type AcquisitionAttributionStatus = 'waiting' | 'failed' | 'invalid' | 'ready' | 'stale'

export type AcquisitionAttributionRow = {
  platform: string
  source: string
  medium: string
  campaign: string
  first_opens: number
}

export type AcquisitionAttributionGroupKey =
  | 'paid_instagram'
  | 'email'
  | 'instagram_non_paid'
  | 'acttub_web_lost'
  | 'unknown'
  | 'google_play_organic'
  | 'other'

export const ACQUISITION_GROUP_LABELS: Record<AcquisitionAttributionGroupKey, string> = {
  paid_instagram: '인스타그램 광고',
  email: '메일',
  instagram_non_paid: '인스타그램 · 광고 여부 미확인',
  acttub_web_lost: 'acttub_web · 원출처 유실',
  unknown: '미확인 · direct / not set',
  google_play_organic: 'Google Play 자연 유입',
  other: '기타',
}

export type AcquisitionAttributionModel = {
  status: AcquisitionAttributionStatus
  statusMessage: string
  error: string | null
  metric: 'first_open' | null
  fetchedAt: string | null
  windowStart: string | null
  windowEnd: string | null
  timezone: string | null
  granularity: 'minute' | null
  provisional: boolean | null
  total: number | null
  rows: AcquisitionAttributionRow[]
  groups: Record<AcquisitionAttributionGroupKey, number | null>
  qualityWarnings: string[]
  partial: boolean
  staleMinutes: number | null
}

type SectionLike = {
  ok?: unknown
  error?: unknown
  data?: unknown
}

const GROUP_KEYS = Object.keys(ACQUISITION_GROUP_LABELS) as AcquisitionAttributionGroupKey[]
const INSTAGRAM_SOURCES = new Set(['instagram', 'ig'])
const PAID_MEDIA = new Set(['paid_social', 'paid', 'cpc', 'ppc'])
const UNKNOWN_SOURCES = new Set(['', '(direct)', 'direct', '(not set)', 'not set', 'not_set'])
const UNKNOWN_MEDIA = new Set(['', '(none)', 'none', '(not set)', 'not set', 'not_set'])
const GOOGLE_PLAY_SOURCES = new Set(['google-play', 'google_play'])
const HOUR_MS = 60 * 60 * 1000
const DAY_MS = 24 * HOUR_MS

function emptyGroups(): Record<AcquisitionAttributionGroupKey, null> {
  return Object.fromEntries(GROUP_KEYS.map((key) => [key, null])) as Record<AcquisitionAttributionGroupKey, null>
}

function baseModel(status: AcquisitionAttributionStatus, statusMessage: string, error: string | null = null): AcquisitionAttributionModel {
  return {
    status,
    statusMessage,
    error,
    metric: null,
    fetchedAt: null,
    windowStart: null,
    windowEnd: null,
    timezone: null,
    granularity: null,
    provisional: null,
    total: null,
    rows: [],
    groups: emptyGroups(),
    qualityWarnings: [],
    partial: false,
    staleMinutes: null,
  }
}

function record(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : null
}

function normalized(value: string): string {
  return value.trim().toLowerCase()
}

function isCount(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
}

function validIso(value: unknown): value is string {
  return typeof value === 'string' && value.trim() !== '' && Number.isFinite(Date.parse(value))
}

function validRow(value: unknown): value is AcquisitionAttributionRow {
  const row = record(value)
  return Boolean(
    row &&
    typeof row.platform === 'string' &&
    typeof row.source === 'string' &&
    typeof row.medium === 'string' &&
    typeof row.campaign === 'string' &&
    isCount(row.first_opens)
  )
}

export function acquisitionGroupFor(row: Pick<AcquisitionAttributionRow, 'source' | 'medium'>): AcquisitionAttributionGroupKey {
  const source = normalized(row.source)
  const medium = normalized(row.medium)

  // 광고는 source와 medium이 모두 명시적인 allowlist에 맞을 때만 인정한다.
  // referrer, campaign 이름, 기타 문자열로 광고 여부를 추정하지 않는다.
  if (INSTAGRAM_SOURCES.has(source) && PAID_MEDIA.has(medium)) return 'paid_instagram'
  if (medium === 'email') return 'email'
  if (INSTAGRAM_SOURCES.has(source)) return 'instagram_non_paid'
  if (source === 'acttub_web') return 'acttub_web_lost'
  if (UNKNOWN_SOURCES.has(source) || (source === '(direct)' && UNKNOWN_MEDIA.has(medium))) return 'unknown'
  if (GOOGLE_PLAY_SOURCES.has(source) && medium === 'organic') return 'google_play_organic'
  return 'other'
}

function grouped(rows: AcquisitionAttributionRow[]): Record<AcquisitionAttributionGroupKey, number> {
  const result = Object.fromEntries(GROUP_KEYS.map((key) => [key, 0])) as Record<AcquisitionAttributionGroupKey, number>
  for (const row of rows) result[acquisitionGroupFor(row)] += row.first_opens
  return result
}

function qualityWarnings(quality: Record<string, unknown>): string[] {
  const warnings: string[] = []
  if (quality.subject_to_thresholding === true) warnings.push('개인정보 보호 임계값 적용으로 일부 값이 숨겨질 수 있음')
  if (quality.data_loss_from_other_row === true) warnings.push('기타 행 한도 때문에 일부 출처가 합쳐지거나 잘렸을 수 있음')
  if (quality.sampled === true) warnings.push('표본 추출된 보고서라 실제 전체와 다를 수 있음')
  return warnings
}

/**
 * sections.app 전체를 받아 최근 24시간 first_open 출처를 화면용 모델로 바꾼다.
 * 결측·실패·오래됨·부분 데이터는 실제 0과 절대 합치지 않는다.
 */
export function parseAcquisitionAttribution(appSection: SectionLike | null | undefined, now = Date.now()): AcquisitionAttributionModel {
  if (!appSection) return baseModel('waiting', '새 수집 필드 대기 중')
  if (appSection.ok !== true) {
    const error = typeof appSection.error === 'string' && appSection.error.trim() ? appSection.error : '앱 구역 수집 실패'
    return baseModel('failed', '앱 데이터 수집 실패', error)
  }

  const appData = record(appSection.data)
  if (!appData || !Object.prototype.hasOwnProperty.call(appData, 'acquisition_24h')) {
    return baseModel('waiting', '새 수집 필드 대기 중')
  }

  const raw = record(appData.acquisition_24h)
  if (!raw) return baseModel('invalid', '최근 24시간 유입 보고서 형식 오류', 'acquisition_24h가 객체가 아님')
  if (raw.ok !== true) {
    const error = typeof raw.error === 'string' && raw.error.trim() ? raw.error : '최근 24시간 유입 보고서 수집 실패'
    return baseModel('failed', '최근 24시간 유입 보고서 수집 실패', error)
  }

  const errors: string[] = []
  if (raw.metric !== 'first_open') errors.push('metric이 first_open이 아님')
  if (!validIso(raw.fetched_at)) errors.push('fetched_at이 올바른 ISO 시각이 아님')
  if (!validIso(raw.window_start)) errors.push('window_start가 올바른 ISO 시각이 아님')
  if (!validIso(raw.window_end)) errors.push('window_end가 올바른 ISO 시각이 아님')
  if (typeof raw.timezone !== 'string' || !raw.timezone.trim()) errors.push('timezone이 비어 있음')
  if (raw.granularity !== 'minute') errors.push('granularity가 minute이 아님')
  if (raw.provisional !== true) errors.push('provisional이 true가 아님')
  if (!isCount(raw.total)) errors.push('total이 0 이상의 정수가 아님')
  if (!Array.isArray(raw.rows)) errors.push('rows가 배열이 아님')

  const quality = record(raw.quality)
  if (!quality ||
      typeof quality.subject_to_thresholding !== 'boolean' ||
      typeof quality.data_loss_from_other_row !== 'boolean' ||
      typeof quality.sampled !== 'boolean') {
    errors.push('quality 플래그 형식이 올바르지 않음')
  }

  const rawRows = Array.isArray(raw.rows) ? raw.rows : []
  const rows = rawRows.filter(validRow)
  const malformedRows = rawRows.length - rows.length
  if (malformedRows > 0) errors.push(`행 ${malformedRows}개 형식 오류`)

  if (validIso(raw.window_start) && validIso(raw.window_end)) {
    const duration = Date.parse(raw.window_end) - Date.parse(raw.window_start)
    if (duration !== DAY_MS) errors.push('조회 구간이 정확히 24시간이 아님')
  }

  if (isCount(raw.total) && malformedRows === 0) {
    const sum = rows.reduce((value, row) => value + row.first_opens, 0)
    if (sum !== raw.total) errors.push(`total ${raw.total}과 rows 합계 ${sum}이 다름`)
  }

  if (errors.length > 0) {
    const invalid = baseModel('invalid', malformedRows > 0 ? '부분 데이터 · 형식 오류' : '최근 24시간 유입 보고서 형식 오류', errors.join(' · '))
    invalid.partial = malformedRows > 0 && rows.length > 0
    invalid.rows = rows
    invalid.fetchedAt = validIso(raw.fetched_at) ? raw.fetched_at : null
    invalid.windowStart = validIso(raw.window_start) ? raw.window_start : null
    invalid.windowEnd = validIso(raw.window_end) ? raw.window_end : null
    invalid.timezone = typeof raw.timezone === 'string' ? raw.timezone : null
    invalid.qualityWarnings = quality ? qualityWarnings(quality) : []
    return invalid
  }

  const fetchedAt = raw.fetched_at as string
  const ageMs = now - Date.parse(fetchedAt)
  const stale = ageMs > HOUR_MS
  return {
    status: stale ? 'stale' : 'ready',
    statusMessage: stale ? '최신 수집이 1시간 넘게 지남' : '수집됨',
    error: null,
    metric: 'first_open',
    fetchedAt,
    windowStart: raw.window_start as string,
    windowEnd: raw.window_end as string,
    timezone: raw.timezone as string,
    granularity: 'minute',
    provisional: true,
    total: raw.total as number,
    rows,
    groups: grouped(rows),
    qualityWarnings: qualityWarnings(quality!),
    partial: false,
    staleMinutes: stale ? Math.floor(ageMs / 60_000) : null,
  }
}

export function formatKstMinute(iso: string | null): string {
  if (!iso || !Number.isFinite(Date.parse(iso))) return '—'
  const parts = new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(iso))
  const get = (type: Intl.DateTimeFormatPartTypes) => parts.find((part) => part.type === type)?.value ?? ''
  return `${get('month')}/${get('day')} ${get('hour')}:${get('minute')}`
}

export function formatKstWindow(start: string | null, end: string | null): string {
  if (!start || !end) return '—'
  return `${formatKstMinute(start)} ~ ${formatKstMinute(end)} KST`
}

const TRACKING_SLUG = /^[a-z0-9][a-z0-9_-]{0,63}$/

export function validateTrackingSlug(value: string, required = true): string | null {
  const slug = value.trim()
  if (!slug) return required ? '필수 입력입니다.' : null
  if (slug.includes('@')) return '이메일 주소나 개인정보를 넣지 마세요.'
  if (!TRACKING_SLUG.test(slug)) return '영문 소문자·숫자·_·-만 사용하세요(최대 64자).'
  return null
}

export function buildTrackingUrl(channel: 'instagram' | 'email', campaign: string, content = ''): string {
  const campaignError = validateTrackingSlug(campaign)
  const contentError = validateTrackingSlug(content, false)
  if (campaignError || contentError) throw new Error(campaignError ?? contentError ?? '추적 링크 입력 오류')

  const params = new URLSearchParams()
  if (channel === 'instagram') {
    params.set('utm_source', 'instagram')
    params.set('utm_medium', 'paid_social')
  } else {
    params.set('utm_source', 'acttub')
    params.set('utm_medium', 'email')
  }
  params.set('utm_campaign', campaign.trim())
  if (content.trim()) params.set('utm_content', content.trim())
  return `https://acttub.com/app?${params.toString()}`
}
