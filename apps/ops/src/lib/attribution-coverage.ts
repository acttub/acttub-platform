/**
 * 가입 유입 기록의 커버리지(SOMA-643). 앱 가입 중 "기록 없음" 한 덩어리를 원인별로 나눈다.
 * 운영 API ops-core 의 signup_rows(+ signup_attributions)만 쓴다. 새 필드(signup_client·airbridge_lookup_pending·
 * recorded_via)가 없는 옛 스냅샷도 그대로 그려야 하므로 모두 선택 필드로 읽는다.
 *
 * 분류 순서(앱 가입만): 기록 있음 → 가입 미완료 → 서버 조회 중 → 옛 앱 → 진짜 누락.
 * 웹 가입은 종전 그대로 기록 있음 / 없음(webUnrecorded)만 가른다 — 미태깅 웹은 문제가 아니라 진짜 누락에 넣지 않는다.
 */

/**
 * 가입 유입 귀속을 보내는 첫 앱 판. apps/mobile/app.json 의 version 이 올라간 커밋과 귀속 API 호출 커밋(2026-10-01,
 * 6faa0149)은 0.1.3(10-07) 빌드부터 실렸다. 운영 기록으로도 앱 귀속은 10/08 가입부터 쌓이기 시작했다(SOMA-643 대조).
 * 바꾸려면 이 상수만 고친다.
 */
export const ATTRIBUTION_MIN_APP_VERSION = '0.1.3'

export type RecordedVia = 'app' | 'server' | 'web'
export type CoverageBucket = 'recorded' | 'incomplete' | 'pending' | 'old_app' | 'missing' | 'web_unrecorded'

export type AttributionCoverage = {
  /** 출처가 기록된 가입(웹 UTM 포함). */
  recorded: number
  identified: number
  unattributed: number
  /** 기록한 쪽별 식별/미귀속. recorded_via 가 없는 옛 행은 app(웹 UTM 은 web). */
  recordedVia: Record<RecordedVia, { identified: number; unattributed: number }>
  /** 가입 미완료 — 기록 없음 + 프로필 없음(경력 null·방향 비어 있음). 분모에서 뺀다. */
  incomplete: number
  /** 옛 앱 — 귀속을 보내지 않는 판. oldAppEstimated 는 그중 signup_client 없이 discovery_answered=false 로 추정한 수. */
  oldApp: number
  oldAppEstimated: number
  /** 서버 조회 중 — 서버가 Airbridge 를 아직 찾는 중. */
  pending: number
  /** 진짜 누락 — 새 앱·가입 완료·기록 없음·조회 중 아님. 문제로 볼 숫자는 이것뿐이다. */
  missing: number
  /** 기록 없는 웹 가입(종전 '기록 없음'의 웹 몫). */
  webUnrecorded: number
  /** 기록률 분모 = 가입 − 가입 미완료. */
  denominator: number
}

export const emptyCoverage = (): AttributionCoverage => ({
  recorded: 0, identified: 0, unattributed: 0,
  recordedVia: { app: { identified: 0, unattributed: 0 }, server: { identified: 0, unattributed: 0 }, web: { identified: 0, unattributed: 0 } },
  incomplete: 0, oldApp: 0, oldAppEstimated: 0, pending: 0, missing: 0, webUnrecorded: 0, denominator: 0,
})

const text = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)

/** `app/0.1.4` → [0,1,4]. 앱 판이 아니거나 읽을 수 없으면 null. */
export function parseAppClient(client: unknown): number[] | null {
  const m = /^app\/(\d+(?:\.\d+)*)$/.exec(text(client) ?? '')
  return m ? m[1].split('.').map(Number) : null
}

export function compareVersions(a: number[], b: number[]): number {
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const d = (a[i] ?? 0) - (b[i] ?? 0)
    if (d !== 0) return d < 0 ? -1 : 1
  }
  return 0
}

export function recordedViaOf(attribution: Record<string, unknown>): RecordedVia {
  const v = attribution.recorded_via
  if (v === 'app' || v === 'server' || v === 'web') return v
  return attribution.source === 'web_utm' ? 'web' : 'app'
}

/** 프로필 칸이 있는 서버에서 경력이 null 이고 방향이 비어 있으면 미완료. 칸이 없는 옛 서버는 알 수 없으므로 미완료로 보지 않는다. */
function profileMissing(row: Record<string, unknown>): boolean {
  if (!('experience' in row) || !('directions' in row)) return false
  return row.experience == null && Array.isArray(row.directions) && row.directions.length === 0
}

/** 옛 앱인가. signup_client 가 앱 판이면 그 판으로(정확), 없으면 discovery_answered=false 로 추정한다. */
function oldApp(row: Record<string, unknown>): { old: boolean; estimated: boolean } {
  const version = parseAppClient(row.signup_client)
  if (version) return { old: compareVersions(version, ATTRIBUTION_MIN_APP_VERSION.split('.').map(Number)) < 0, estimated: false }
  // 질문(SOMA-649)은 귀속을 보내는 앱과 함께 나갔다. 답한 행이 없으면 질문이 없던 앱일 가능성이 크다 — 추정이다.
  return { old: row.discovery_answered === false, estimated: true }
}

export function classifyCoverage(
  row: Record<string, unknown>,
  attribution: Record<string, unknown> | undefined,
  isApp: boolean,
): { bucket: CoverageBucket; estimated: boolean; via?: RecordedVia } {
  if (attribution) return { bucket: 'recorded', estimated: false, via: recordedViaOf(attribution) }
  if (!isApp) return { bucket: 'web_unrecorded', estimated: false }
  if (profileMissing(row)) return { bucket: 'incomplete', estimated: false }
  if (row.airbridge_lookup_pending === true) return { bucket: 'pending', estimated: false }
  const old = oldApp(row)
  if (old.old) return { bucket: 'old_app', estimated: old.estimated }
  return { bucket: 'missing', estimated: false }
}

/** 한 가입을 coverage 에 더한다. identified: 기록된 가입이 광고로 식별됐는가(미귀속이 아님). */
export function addCoverage(
  cov: AttributionCoverage,
  result: ReturnType<typeof classifyCoverage>,
  identified: boolean,
): void {
  switch (result.bucket) {
    case 'recorded': {
      cov.recorded += 1
      if (identified) cov.identified += 1
      else cov.unattributed += 1
      cov.recordedVia[result.via!][identified ? 'identified' : 'unattributed'] += 1
      break
    }
    case 'incomplete': cov.incomplete += 1; break
    case 'pending': cov.pending += 1; break
    case 'old_app': cov.oldApp += 1; if (result.estimated) cov.oldAppEstimated += 1; break
    case 'missing': cov.missing += 1; break
    case 'web_unrecorded': cov.webUnrecorded += 1; break
  }
  if (result.bucket !== 'incomplete') cov.denominator += 1
}

/** 일별 진짜 누락 — 새 앱 가입(옛 앱·미완료 제외) 대비 누락. */
export type MissingDay = { date: string; newApp: number; pending: number; missing: number }

export function addMissingDay(days: Map<string, MissingDay>, date: string, bucket: CoverageBucket, isApp: boolean): void {
  if (!isApp || bucket === 'incomplete' || bucket === 'old_app') return
  const day = days.get(date) ?? { date, newApp: 0, pending: 0, missing: 0 }
  day.newApp += 1
  if (bucket === 'pending') day.pending += 1
  if (bucket === 'missing') day.missing += 1
  days.set(date, day)
}

export const sortedMissingDays = (days: Map<string, MissingDay>): MissingDay[] =>
  [...days.values()].sort((a, b) => a.date.localeCompare(b.date))
