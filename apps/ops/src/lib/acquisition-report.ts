/** 서버에서만 수집본을 검사한다. 브라우저에서 쓰는 추적 링크 함수와 분리한다. */
import { z } from 'astro/zod'
import { ACQUISITION_GROUP_LABELS, acquisitionGroupFor, type AcquisitionGroup } from './acquisition-attribution'
import { DAY } from './days'
import { at, sum, text } from './rows'
import { count, fields } from './schema'
import type { SnapshotLike } from './snapshot'

const QUALITY_WARNINGS = {
  subject_to_thresholding: '개인정보 보호 임계값 적용으로 일부 값이 숨겨질 수 있음',
  data_loss_from_other_row: '기타 행 한도 때문에 일부 출처가 합쳐지거나 잘렸을 수 있음',
  sampled: '표본 추출된 보고서라 실제 전체와 다를 수 있음',
}

const row = z.looseObject({
  platform: z.string(), source: z.string(), medium: z.string(), campaign: z.string(), first_opens: count,
})
type ReportRow = z.infer<typeof row>
const timestamp = z.string().refine((value) => Number.isFinite(at(value)))
const flag = z.boolean().nullable().catch(null)
const flags = Object.keys(QUALITY_WARNINGS) as (keyof typeof QUALITY_WARNINGS)[]
const quality = z.object(fields(flags, flag))

// 한 칸이 깨져도 다른 칸의 값은 표시한다. 오류는 스키마에 적은 순서로 모은다.
const field = <T>(shape: z.ZodType<T>, message: string) => shape.nullable().catch(null)
  .transform((value) => ({ value, error: value === null ? message : null }))
const report = z.object({
  ok: z.boolean().catch(false),
  error: z.string().nullable().catch(null),
  metric: field(z.literal('first_open'), 'metric이 first_open이 아님'),
  fetched_at: field(timestamp, 'fetched_at이 올바른 ISO 시각이 아님'),
  window_start: field(timestamp, 'window_start가 올바른 ISO 시각이 아님'),
  window_end: field(timestamp, 'window_end가 올바른 ISO 시각이 아님'),
  timezone: field(z.string().trim().min(1), 'timezone이 비어 있음'),
  granularity: field(z.literal('minute'), 'granularity가 minute이 아님'),
  provisional: field(z.literal(true), 'provisional이 true가 아님'),
  total: field(count, 'total이 0 이상의 정수가 아님'),
  rows: field(z.array(row.nullable().catch(null)), 'rows가 배열이 아님'),
  quality: quality.nullable().catch(null),
})

/** 수집본의 app 구역에서 보고서를 읽는다. 없음, 실패, 오래됨, 일부만 온 것을 실제 0과 섞지 않는다. */
export function parseAcquisitionAttribution(section: Partial<SnapshotLike['sections'][string]> | null | undefined, now = Date.now()) {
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
  const parsed = report.safeParse(raw)
  if (!parsed.success) return result('invalid', '최근 24시간 유입 보고서 형식 오류', 'acquisition_24h가 객체가 아님')
  const { ok, error, quality, ...values } = parsed.data
  if (ok !== true) return result('failed', '최근 24시간 유입 보고서 수집 실패', text(error) ?? '최근 24시간 유입 보고서 수집 실패')

  const entries = values.rows.value ?? []
  const rows = entries.filter((row) => row !== null)
  const malformed = entries.length - rows.length
  const total = values.total.value, sumOfRows = sum(rows.map((row) => row.first_opens))
  const fetchedAt = values.fetched_at.value, windowStart = values.window_start.value, windowEnd = values.window_end.value
  const errors = Object.values(values).map((field) => field.error).filter((error) => error !== null)
  if (!quality || Object.values(quality).includes(null)) errors.push('quality 플래그 형식이 올바르지 않음')
  if (malformed) errors.push(`행 ${malformed}개 형식 오류`)
  if (windowStart && windowEnd && at(windowEnd) - at(windowStart) !== DAY) errors.push('조회 구간이 정확히 24시간이 아님')
  if (total !== null && !malformed && sumOfRows !== total) errors.push(`total ${total}과 rows 합계 ${sumOfRows}이 다름`)

  const qualityWarnings = flags.filter((key) => quality?.[key]).map((key) => QUALITY_WARNINGS[key])
  const read = { rows, fetchedAt, windowStart, windowEnd, qualityWarnings }
  if (errors.length) {
    return { ...result('invalid', malformed ? '부분 데이터 · 형식 오류' : '최근 24시간 유입 보고서 형식 오류', errors.join(' · ')), ...read, partial: malformed > 0 && rows.length > 0 }
  }
  const age = now - at(fetchedAt)
  return age > DAY / 24
    ? { ...result('stale', '최신 수집이 1시간 넘게 지남', null, rows), ...read, staleMinutes: Math.floor(age / 60_000) }
    : { ...result('ready', '수집됨', null, rows), ...read }
}
