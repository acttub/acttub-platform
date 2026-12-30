/** 최근 24시간 앱 첫 실행(first_open)의 출처 보고서와, 광고에 붙일 추적 링크. */
import { DAY, kstHm } from './days'
import { at, list, sum, text, type Row } from './rows'

export const ACQUISITION_GROUP_LABELS = {
  paid_instagram: '인스타그램 광고',
  email: '메일',
  instagram_non_paid: '인스타그램 · 광고 여부 미확인',
  acttub_web_lost: 'acttub_web · 원출처 유실',
  unknown: '미확인 · direct / not set',
  google_play_organic: 'Google Play 자연 유입',
  other: '기타',
}
export type AcquisitionGroup = keyof typeof ACQUISITION_GROUP_LABELS
const QUALITY_WARNINGS = {
  subject_to_thresholding: '개인정보 보호 임계값 적용으로 일부 값이 숨겨질 수 있음',
  data_loss_from_other_row: '기타 행 한도 때문에 일부 출처가 합쳐지거나 잘렸을 수 있음',
  sampled: '표본 추출된 보고서라 실제 전체와 다를 수 있음',
}

/** 광고는 source 와 medium 이 둘 다 정해 둔 값일 때만 인정한다. referrer 나 캠페인 이름으로 짐작하지 않는다. */
export function acquisitionGroupFor(row: { source: string; medium: string }): AcquisitionGroup {
  const source = row.source.trim().toLowerCase(), medium = row.medium.trim().toLowerCase(), instagram = ['instagram', 'ig'].includes(source)
  if (instagram && ['paid_social', 'paid', 'cpc', 'ppc'].includes(medium)) return 'paid_instagram'
  if (medium === 'email') return 'email'
  if (instagram) return 'instagram_non_paid'
  if (source === 'acttub_web') return 'acttub_web_lost'
  if (['', '(direct)', 'direct', '(not set)', 'not set', 'not_set'].includes(source)) return 'unknown'
  if (['google-play', 'google_play'].includes(source) && medium === 'organic') return 'google_play_organic'
  return 'other'
}

const isCount = (value: unknown) => Number.isSafeInteger(value) && Number(value) >= 0
type ReportRow = { platform: string; source: string; medium: string; campaign: string; first_opens: number }
const isReportRow = (row: Row): row is ReportRow =>
  ['platform', 'source', 'medium', 'campaign'].every((key) => typeof row[key] === 'string') && isCount(row.first_opens)

/** 수집본의 app 구역에서 보고서를 읽는다. 없음, 실패, 오래됨, 일부만 온 것을 실제 0과 섞지 않는다. */
export function parseAcquisitionAttribution(section: { ok?: boolean; error?: string | null; data?: any } | null | undefined, now = Date.now()) {
  const result = (status: 'waiting' | 'failed' | 'invalid' | 'ready' | 'stale', statusMessage: string, error: string | null = null, report: ReportRow[] | null = null) => ({
    status, statusMessage, error, total: report && sum(report.map((row) => row.first_opens)),
    groups: Object.fromEntries(Object.keys(ACQUISITION_GROUP_LABELS).map((group) =>
      [group, report && sum(report.filter((row) => acquisitionGroupFor(row) === group).map((row) => row.first_opens))])) as Record<AcquisitionGroup, number | null>,
    rows: [] as ReportRow[], partial: false, fetchedAt: null as string | null, windowStart: null as string | null, windowEnd: null as string | null,
    qualityWarnings: [] as string[], staleMinutes: null as number | null,
  })
  if (section && section.ok !== true) return result('failed', '앱 데이터 수집 실패', text(section.error) ?? '앱 구역 수집 실패')
  const raw = section?.data?.acquisition_24h
  if (raw === undefined) return result('waiting', '새 수집 필드 대기 중')
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return result('invalid', '최근 24시간 유입 보고서 형식 오류', 'acquisition_24h가 객체가 아님')
  if (raw.ok !== true) return result('failed', '최근 24시간 유입 보고서 수집 실패', text(raw.error) ?? '최근 24시간 유입 보고서 수집 실패')

  const rows = list(raw.rows).filter(isReportRow), malformed = Array.isArray(raw.rows) ? raw.rows.length - rows.length : 0
  const time = (key: string) => (Number.isNaN(at(raw[key])) ? null : String(raw[key]))
  const total = sum(rows.map((row) => row.first_opens)), span = at(raw.window_end) - at(raw.window_start), age = now - at(raw.fetched_at)
  const errors = [
    raw.metric !== 'first_open' && 'metric이 first_open이 아님',
    !time('fetched_at') && 'fetched_at이 올바른 ISO 시각이 아님',
    !time('window_start') && 'window_start가 올바른 ISO 시각이 아님',
    !time('window_end') && 'window_end가 올바른 ISO 시각이 아님',
    !text(raw.timezone) && 'timezone이 비어 있음',
    raw.granularity !== 'minute' && 'granularity가 minute이 아님',
    raw.provisional !== true && 'provisional이 true가 아님',
    !isCount(raw.total) && 'total이 0 이상의 정수가 아님',
    !Array.isArray(raw.rows) && 'rows가 배열이 아님',
    Object.keys(QUALITY_WARNINGS).some((key) => typeof raw.quality?.[key] !== 'boolean') && 'quality 플래그 형식이 올바르지 않음',
    malformed > 0 && `행 ${malformed}개 형식 오류`,
    !Number.isNaN(span) && span !== DAY && '조회 구간이 정확히 24시간이 아님',
    isCount(raw.total) && !malformed && total !== raw.total && `total ${raw.total}과 rows 합계 ${total}이 다름`,
  ].filter((error) => error !== false)
  const read = {
    rows, fetchedAt: time('fetched_at'), windowStart: time('window_start'), windowEnd: time('window_end'),
    qualityWarnings: Object.entries(QUALITY_WARNINGS).filter(([key]) => raw.quality?.[key] === true).map(([, warning]) => warning),
  }
  if (errors.length) {
    return { ...result('invalid', malformed ? '부분 데이터 · 형식 오류' : '최근 24시간 유입 보고서 형식 오류', errors.join(' · ')), ...read, partial: malformed > 0 && rows.length > 0 }
  }
  return age > DAY / 24
    ? { ...result('stale', '최신 수집이 1시간 넘게 지남', null, rows), ...read, staleMinutes: Math.floor(age / 60_000) }
    : { ...result('ready', '수집됨', null, rows), ...read }
}

export const formatKstWindow = (start: string | null, end: string | null) => (start && end ? `${kstHm(start)} ~ ${kstHm(end)} KST` : '—')

export function validateTrackingSlug(value: string, required = true): string | null {
  const slug = value.trim()
  if (!slug) return required ? '필수 입력입니다.' : null
  if (slug.includes('@')) return '이메일 주소나 개인정보를 넣지 마세요.'
  return /^[a-z0-9][a-z0-9_-]{0,63}$/.test(slug) ? null : '영문 소문자·숫자·_·-만 사용하세요(최대 64자).'
}

export function buildTrackingUrl(channel: string, campaign: string, content = ''): string {
  const error = validateTrackingSlug(campaign) ?? validateTrackingSlug(content, false)
  if (error) throw new Error(error)
  const [source, medium] = channel === 'instagram' ? ['instagram', 'paid_social'] : ['acttub', 'email']
  const params = new URLSearchParams({ utm_source: source, utm_medium: medium, utm_campaign: campaign.trim() })
  if (content.trim()) params.set('utm_content', content.trim())
  return `https://acttub.com/app?${params}`
}
