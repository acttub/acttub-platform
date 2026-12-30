import snapshotJson from '../data/ops-snapshot.json'
import { GITHUB_TIMEOUT_MS } from './github-write'
export { elapsed } from './ops-refresh'
import { readBranchSnapshotCached } from './snapshot-source'
import { AdminApiError, adminFetch } from './admin-api'
import { env } from './env'
import { teamActorsJson } from './private-data'

export type Section = {
  ok: boolean
  error: string | null
  error_code?: string | null
  data: Record<string, any> | null
}
export type Probe = {
  label: string
  url: string
  status: number | null
  ms: number | null
  error: string | null
}
export type ConsentProbe = {
  status: number | null
  error: string | null
  documents: Array<{ type: string; version: string; published_at: string }>
}

export type Snapshot = {
  generated_at: string
  collector_version: string
  sections: Record<string, Section>
}

/**
 * 스냅샷은 `ops-data` 브랜치에서 요청 때 읽는다(메모리 + ETag 캐시. 규칙은 snapshot-source.ts).
 * 이미지에 든 `src/data/ops-snapshot.json` 은 빈 자리표시자라, 저장소를 못 읽으면 화면에 그 사실을 적는다.
 */
async function readBranchSnapshot(): Promise<Snapshot> {
  return (await readBranchSnapshotCached()) as Snapshot
}

/**
 * 화면 코드는 `sections.traffic.ok` 처럼 구역이 있다고 보고 읽는 곳이 스무 곳 넘는다.
 * 스냅샷에 구역 하나가 없으면 그 전부가 터져 /ops 가 통째로 500 이 됐다 —
 * 수집기가 구역을 새로 넣거나 이름을 바꾸는 도중에 실제로 걸릴 수 있는 길이다.
 * 읽어들이는 자리에서 한 번 채워 두면 나머지는 이미 있는 "미연결" 표시로 흘러간다.
 */
function fillMissingSections(snapshot: Snapshot): Snapshot {
  const sections = { ...(snapshot.sections ?? {}) }
  for (const name of EXPECTED_SECTIONS) {
    if (!sections[name]) {
      sections[name] = { ok: false, error: '스냅샷에 이 구역이 없다', data: null }
    }
  }
  return { ...snapshot, sections }
}

type ReadSnapshotOptions = {
  /** 운영 DB 숫자를 쓰지 않는 화면은 false 로 불러 그 읽기를 기다리지 않는다. */
  core?: boolean
  readBranchSnapshot?: () => Promise<Snapshot>
  readLiveCore?: () => Promise<Record<string, any> | null>
}

/**
 * 코어(운영 DB 숫자)는 수집기가 하루 한 번 뜨는 DB 백업(04:00)에서 센다 — 그래서 최대 하루 늦었다.
 * 운영 API 의 `GET /v2/admin/ops-core` 가 **같은 SQL 을 운영 DB 에서 바로** 돌려 주므로,
 * 요청 시점에 그것을 읽어 스냅샷의 core 를 덮는다(`source: 'live'`, `as_of` = 지금).
 *
 * - 토큰(`ACTTUB_ADMIN_TOKEN`, /ops/sessions 와 같은 것)이 없으면 아무것도 안 한다.
 * - 실패하면 백업 값을 그대로 쓰고 사유를 `core.data.live_error` 에 남긴다(개요 "지금 확인할 것").
 * - 한 인스턴스 안에서 1분 동안은 다시 부르지 않는다. 600줄 SQL 이라 페이지마다 돌 이유가 없다.
 * - 1분이 지나도 5분 안이면 직전 값을 바로 쓰고 새 값은 뒤에서 받아 둔다(SOMA-752). 예전엔 1분마다
 *   다음 화면이 SQL(운영 DB 2.5초 + 왕복)을 통째로 기다려 4~5초씩 멈췄다. 화면의 "운영 DB 기준 시각"
 *   (`as_of`)이 그대로 따라오므로 얼마나 묵은 값인지는 숨지 않는다.
 * - 5분이 넘었거나 인스턴스에 값이 없으면 예전처럼 기다린다. 뒤에서 받다 실패하면 직전 값을 유지하고
 *   다음 요청이 다시 시도한다.
 */
export const LIVE_CORE_TTL_MS = 60_000
export const LIVE_CORE_STALE_MAX_MS = 5 * 60_000

/** 팀으로 볼 배우 가명 8자리. 게스트는 이메일이 없어 서버 이메일 목록으로 못 거른다. */
function normalizeTeamActors(value: unknown, options: { strict?: boolean } = {}): string[] | null {
  if (!Array.isArray(value)) return null
  const actors = value.map((row: any) => String(row?.actor ?? row ?? '').trim().toLowerCase())
  const validActors = actors.filter((actor: string) => /^[0-9a-f]{8}$/.test(actor))
  if (options.strict && validActors.length !== actors.length) return null
  return Array.from(new Set(validActors)).sort()
}

export function teamActors(): string[] {
  return normalizeTeamActors(teamActorsJson().actors) ?? []
}

let liveCoreCache: { at: number; data: Record<string, any> } | null = null
let liveCoreInflight: Promise<Record<string, any> | null> | null = null

type LiveCoreDependencies = { fetch?: typeof fetch; now?: () => number; token?: string | null }

async function fetchLiveCore(token: string, deps: LiveCoreDependencies): Promise<Record<string, any> | null> {
  try {
    const data = await adminFetch('/ops-core', {
      subject: '운영 숫자', query: { exclude_actors: teamActors() }, timeoutMs: 10_000, request: deps.fetch, token,
    }) as any
    if (!Array.isArray(data?.metrics)) throw new AdminApiError('운영 숫자 응답에 지표가 없습니다.')
    liveCoreCache = { at: (deps.now ?? Date.now)(), data }
    return data
  } catch (error) {
    // 404 = 운영 API 에 아직 이 경로가 안 올라갔다(acttub-platform 배포 전). 경고 없이 백업 값을 쓴다 —
    // 화면 기준 시각이 "DB 백업 …"으로 남아 어느 값인지는 드러난다.
    if (error instanceof AdminApiError && error.status === 404) return null
    throw error
  }
}

function startLiveCore(token: string, deps: LiveCoreDependencies) {
  if (!liveCoreInflight) {
    liveCoreInflight = fetchLiveCore(token, deps).finally(() => {
      liveCoreInflight = null
    })
  }
  return liveCoreInflight
}

export async function readLiveCore(deps: LiveCoreDependencies = {}): Promise<Record<string, any> | null> {
  const token = deps.token === undefined ? env('ACTTUB_ADMIN_TOKEN') : deps.token
  if (!token) return null
  const now = deps.now ?? Date.now
  const age = liveCoreCache ? now() - liveCoreCache.at : Infinity
  if (liveCoreCache && age < LIVE_CORE_TTL_MS) return liveCoreCache.data
  if (liveCoreCache && age < LIVE_CORE_STALE_MAX_MS) {
    // 뒤에서 받는다. 실패해도 이 요청은 직전 값으로 끝나고 다음 요청이 다시 시도한다.
    startLiveCore(token, deps).catch(() => {})
    return liveCoreCache.data
  }
  return startLiveCore(token, deps)
}

/** 테스트 전용. */
export function resetLiveCoreCacheForTest() {
  liveCoreCache = null
  liveCoreInflight = null
}

export const CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE = 'core_team_actor_exclusion_mismatch'
export const CORE_TEAM_ACTOR_EXCLUSION_ERROR = '팀 제외 목록이 백업 집계에 반영되지 않아 코어 지표를 표시하지 않습니다'
export const CORE_TEAM_ACTOR_EXCLUSION_UI_MESSAGE = '팀 제외 목록이 백업 집계에 반영되지 않아 지표를 잠시 숨겼습니다. 운영 데이터가 복구되거나 새 백업이 수집되면 다시 표시됩니다.'

function invalidCoreTeamActorExclusion(snapshot: Snapshot): Snapshot {
  return {
    ...snapshot,
    sections: {
      ...snapshot.sections,
      core: { ok: false, error: CORE_TEAM_ACTOR_EXCLUSION_ERROR, error_code: CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE, data: null },
    },
  }
}

/**
 * readSnapshot 이 읽은 persisted core 는 출처가 live/admin-api/rds/backup 무엇이든 저장 시점의 집계다.
 * 가입/퍼널까지 이미 집계된 숫자라 화면에서 일부만 보정할 수 없으므로,
 * 수집기가 쓴 excluded_actors 와 현재 팀 배우 목록이 정확히 같은 집합일 때만 persisted core 를 쓴다.
 * 요청 시점에 readLiveCore 로 직접 읽은 값은 이 guard 뒤 withLiveCore 가 core 전체를 덮어 회복시킨다.
 */
export function isCoreTeamActorExclusionGuardError(section: Section | null | undefined): boolean {
  return section?.ok === false && section.error_code === CORE_TEAM_ACTOR_EXCLUSION_ERROR_CODE
}

export function guardCoreTeamActorExclusion(snapshot: Snapshot, actors: string[] = teamActors()): Snapshot {
  const core = snapshot.sections.core
  if (!core?.data) return snapshot

  const expected = normalizeTeamActors(actors, { strict: true })
  const hasMetadata = Object.prototype.hasOwnProperty.call(core.data, 'excluded_actors')
  const actual = hasMetadata ? normalizeTeamActors(core.data.excluded_actors, { strict: true }) : null

  if (expected === null || (hasMetadata && actual === null)) return invalidCoreTeamActorExclusion(snapshot)
  if (!hasMetadata) return expected.length === 0 ? snapshot : invalidCoreTeamActorExclusion(snapshot)
  if (expected.length !== actual!.length) return invalidCoreTeamActorExclusion(snapshot)
  for (let index = 0; index < expected.length; index += 1) {
    if (expected[index] !== actual![index]) return invalidCoreTeamActorExclusion(snapshot)
  }
  return snapshot
}

/** 스냅샷의 core 를 운영 DB 에서 바로 센 값으로 바꾼다. 실패하면 백업 값에 사유만 붙인다. */
export async function withLiveCore(snapshot: Snapshot, read: () => Promise<Record<string, any> | null>): Promise<Snapshot> {
  try {
    const live = await read()
    if (!live) return snapshot
    return { ...snapshot, sections: { ...snapshot.sections, core: { ok: true, error: null, data: live } } }
  } catch (error) {
    const reason = (error instanceof Error ? error.message : String(error)).slice(0, 160)
    const core = snapshot.sections.core
    if (!core?.data) return snapshot
    return { ...snapshot, sections: { ...snapshot.sections, core: { ...core, data: { ...core.data, live_error: reason } } } }
  }
}

export async function readSnapshot(loggedIn: boolean, options: ReadSnapshotOptions = {}) {
  // 스냅샷(GitHub)과 코어(운영 API)는 서로를 기다릴 이유가 없어 함께 시작한다.
  const liveCore = loggedIn && options.core !== false ? (options.readLiveCore ?? readLiveCore)() : null
  liveCore?.catch(() => {}) // 오류는 아래 withLiveCore 가 받는다. 그 전에 실패해도 처리되지 않은 거절로 보지 않게 한다.
  let snapshot = snapshotJson as Snapshot
  let snapshotStale: string | null = null
  const branchReader = options.readBranchSnapshot ?? readBranchSnapshot

  if (loggedIn) {
    try {
      const parsed = await branchReader()
      if (parsed && typeof parsed === 'object' && parsed.sections) {
        snapshot = parsed as Snapshot
      } else {
        snapshotStale = '저장소 파일 형식이 예상과 다름'
      }
    } catch (error) {
      snapshotStale = error instanceof Error && error.name === 'TimeoutError'
        ? `GitHub가 ${GITHUB_TIMEOUT_MS / 1000}초 안에 답하지 않음`
        : error instanceof Error ? error.message : String(error)
    }
  }
  let filled = guardCoreTeamActorExclusion(fillMissingSections(snapshot))
  if (liveCore) filled = await withLiveCore(filled, () => liveCore)
  return { snapshot: filled, snapshotStale }
}

/** 사용자가 닿는 공개 주소(터널·DNS 포함)가 살아 있는지 본다. 내부망(ACTTUB_API_BASE)으로 부르면 터널이 끊겨도 초록이다. */
const domainTargets = [
  ['보이스 컬러', 'https://voice.acttub.com/'],
  ['내 연기 캐릭터', 'https://acti.acttub.com/'],
  ['링크 허브', 'https://link.acttub.com/'],
  ['나만의 독백', 'https://mono.acttub.com/'],
  ['명대사 월드컵', 'https://pick.acttub.com/'],
  ['이 대사 어느 무대', 'https://stage.acttub.com/'],
  ['대본 리딩', 'https://read.acttub.com/input'],
  ['acttub 코어', 'https://acttub.com/health'],
  ['개인 사이트', 'https://coo001.com/'],
] as const

async function fetchWithTimeout(target: string) {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 5_000)
  const started = performance.now()
  try {
    const response = await fetch(target, {
      method: 'GET',
      signal: controller.signal,
      // 1.0 서버는 X-Acttub-Client 없는 /v2 요청을 426(업데이트 안내)으로 돌려보낸다(ClientVersionFilter).
      // /health 와 다른 도메인은 이 헤더를 보지 않으니 늘 붙여도 된다.
      headers: { 'User-Agent': 'acttub-ops/1', 'X-Acttub-Client': 'ops/1' },
    })
    return {
      response,
      ms: Math.round(performance.now() - started),
      error: null,
    }
  } catch (error) {
    return {
      response: null,
      ms: Math.round(performance.now() - started),
      error: error instanceof Error ? error.message : String(error),
    }
  } finally {
    clearTimeout(timer)
  }
}

const CONSENTS_URL = 'https://acttub.com/v2/consents/documents'

async function probeDomain(label: string, target: string): Promise<Probe> {
  const result = await fetchWithTimeout(target)
  return {
    label,
    url: target,
    status: result.response?.status ?? null,
    ms: result.ms,
    error: result.error,
  }
}

async function probeConsents(): Promise<ConsentProbe> {
  const result = await fetchWithTimeout(CONSENTS_URL)
  if (!result.response) {
    return { status: null, error: result.error, documents: [] }
  }
  try {
    const payload = await result.response.json()
    const raw = Array.isArray(payload) ? payload : payload?.documents
    const documents = Array.isArray(raw)
      ? raw
          .filter((item) => item && typeof item === 'object')
          .map((item) => ({
            type: String(item.type ?? ''),
            version: String(item.version ?? ''),
            published_at: String(item.published_at ?? ''),
          }))
      : []
    return {
      status: result.response.status,
      error: result.response.status === 200 ? null : `HTTP ${result.response.status}`,
      documents,
    }
  } catch {
    return {
      status: result.response.status,
      error: '응답 JSON을 읽지 못함',
      documents: [],
    }
  }
}

export async function runLiveProbes() {
  const [domains, consents] = await Promise.all([
    Promise.all(domainTargets.map(([label, target]) => probeDomain(label, target))),
    probeConsents(),
  ])
  return { domains, consents }
}

const numberFormat = new Intl.NumberFormat('ko-KR')
const dateFormat = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

export function count(value: unknown) {
  return typeof value === 'number' ? numberFormat.format(value) : '—'
}

/** 원 단위 금액. 소수점은 버린다 — 광고비에 10원 미만은 읽을 값이 아니다. */
export function won(value: unknown) {
  return typeof value === 'number' ? `${numberFormat.format(Math.round(value))}원` : '—'
}

export function usd(value: unknown) {
  return typeof value === 'number' ? `$${value.toFixed(2)}` : '—'
}

export function dateTime(value: unknown) {
  if (typeof value !== 'string' && typeof value !== 'number') return '—'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? String(value) : dateFormat.format(parsed)
}

function kstParts(value: unknown): { month: string; day: string; time: string } | null {
  if (typeof value !== 'string' || !value) return null
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return null
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Seoul',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(date)
  const part = (type: 'month' | 'day' | 'hour' | 'minute') =>
    parts.find((item) => item.type === type)?.value ?? ''
  return { month: part('month'), day: part('day'), time: `${part('hour')}:${part('minute')}` }
}

export function kstTime(value: unknown): string {
  return kstParts(value)?.time ?? '—'
}

export function coreSourceLabel(core: any): string {
  if (core.source === 'admin-api') return '운영 API 집계'
  if (core.source !== 'backup') return '운영 DB 직접 집계'
  const asOf = kstParts(core.as_of)
  return asOf ? `백업 덤프 집계 · ${asOf.month}/${asOf.day} ${asOf.time} 기준` : '백업 덤프 집계'
}

/** 수집기가 내보내야 할 구역. 빠지거나 실패하면 「미연결」 경보가 된다. 수집을 그만둔 구역은 여기서 뺀다. */
export const EXPECTED_SECTIONS = ['core', 'app', 'edge', 'review', 'ai_usage', 'traffic', 'funnel', 'tokens', 'seo']

/** 지금 대응할 이상 신호. 도메인·동의 문서는 바깥 확인을 돌린 화면만 넘긴다. */
export function buildAlarms(
  snapshot: Snapshot,
  snapshotStale: string | null,
  probes: { domains: Probe[]; consents: ConsentProbe } | null = null,
): string[] {
  const { sections } = snapshot
  const deadDomains = (probes?.domains ?? []).filter((item) => item.status !== 200)
  const tokens: any[] = sections.tokens?.ok && Array.isArray(sections.tokens.data?.items) ? sections.tokens.data.items : []
  const urgentToken = [...tokens].sort((a, b) => a.days_remaining - b.days_remaining)[0]
  // 누적 실패가 아니라 지금 대응할 최근 24시간 실패만 본다. pending·running 은 도는 중이라 이상이 아니다.
  const operations: any[] = sections.core?.ok && Array.isArray(sections.core.data?.operations) ? sections.core.data.operations : []
  const failedOps = operations.filter((row) => row.status === 'failed' && typeof row.h24 === 'number' && row.h24 > 0)

  return [
    ...(deadDomains.length ? [`응답 이상 ${deadDomains.length}곳`] : []),
    ...(urgentToken?.urgent ? [`${urgentToken.name} ${urgentToken.days_remaining}일 남음`] : []),
    ...failedOps.map((row) => `AI ${row.kind} 실패 ${row.h24}건 (최근 24시간)`),
    ...(probes?.consents.error ? ['동의 문서 조회 실패'] : []),
    ...(snapshotStale ? ['스냅샷을 저장소에서 못 읽음'] : []),
    ...EXPECTED_SECTIONS.filter((name) => !sections[name]?.ok).map((name) => `${name} 미연결`),
  ]
}
