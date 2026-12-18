import snapshotJson from '../data/ops-snapshot.json'
import { readBranchSnapshotCached } from './snapshot-source'
import { acttubApiUrl, env } from './env'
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
  sharedHealthProbe?: boolean
}
export type HealthProbe = {
  status: number | null
  ms: number | null
  error: string | null
  model: string | null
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

async function readBranchSnapshot(): Promise<Snapshot> {
  // 인스턴스 메모리 + ETag 캐시(SOMA-752). 자세한 규칙은 snapshot-source.ts.
  return (await readBranchSnapshotCached()) as Snapshot
}

/**
 * 스냅샷은 빌드에 구워진 것 말고 **`ops-data` 브랜치에서 직접** 읽는다.
 *
 * 예전엔 맥이 이 파일을 main 에 푸시했는데, 그때마다 Vercel 배포 기록이 하나씩
 * 생겼다(ignoreCommand 는 빌드만 건너뛸 뿐 기록은 남는다). Hobby 하루 100건
 * 상한에 걸려 수집 주기를 15분 밑으로 못 내렸다. 그래서 스냅샷을 배포가 아예
 * 생성되지 않는 전용 브랜치(vercel.json 의 git.deploymentEnabled)로 옮겼다.
 * (자격증명은 늘어나지 않는다 — /admin 이 쓰던 GITHUB_TOKEN 그대로다.)
 *
 * ⚠️ main 의 `src/data/ops-snapshot.json` 은 이제 갱신되지 않는다. 아래 폴백은
 * 저장소를 못 읽을 때만 쓰이는 화석이고, 그럴 땐 화면에 그 사실을 적는다.
 */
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

type ReadSnapshotDependencies = {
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

/**
 * Vercel 은 응답을 보낸 뒤의 작업을 `waitUntil` 로 알려 줘야 끝까지 돌린다(@vercel/functions 와 같은
 * 전역 요청 컨텍스트). 없으면(로컬·테스트) 그냥 둔다 — 멈췄다면 다음 요청이 이어서 기다린다.
 */
function keepAlive(promise: Promise<unknown>) {
  try {
    const context = (globalThis as any)[Symbol.for('@vercel/request-context')]?.get?.()
    context?.waitUntil?.(promise)
  } catch {
    // 컨텍스트가 없으면 아무것도 안 한다.
  }
}

type LiveCoreDependencies = { fetch?: typeof fetch; now?: () => number; token?: string | null }

async function fetchLiveCore(token: string, deps: LiveCoreDependencies): Promise<Record<string, any> | null> {
  const doFetch = deps.fetch ?? fetch
  const now = deps.now ?? Date.now
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 10_000)
  try {
    const actors = teamActors()
    const url = acttubApiUrl(`/v2/admin/ops-core${actors.length ? `?exclude_actors=${actors.join(',')}` : ''}`)
    const res = await doFetch(url, {
      headers: { Authorization: `Bearer ${token}` },
      signal: controller.signal,
    })
    // 404 = 운영 API 에 아직 이 경로가 안 올라갔다(acttub-platform 배포 전). 경고 없이 백업 값을 쓴다 —
    // 화면 기준 시각이 "DB 백업 …"으로 남아 어느 값인지는 드러난다.
    if (res.status === 404) return null
    if (!res.ok) throw new Error(`운영 API ops-core HTTP ${res.status}`)
    const data = await res.json()
    if (!data || typeof data !== 'object' || !Array.isArray(data.metrics)) {
      throw new Error('운영 API ops-core 응답에 지표가 없다')
    }
    liveCoreCache = { at: now(), data }
    return data
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') throw new Error('운영 API ops-core 10초 초과')
    throw error
  } finally {
    clearTimeout(timer)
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
    const background = startLiveCore(token, deps).catch(() => null)
    keepAlive(background)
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

export const markTeamActors = guardCoreTeamActorExclusion

/** 스냅샷의 core 를 운영 DB 에서 바로 센 값으로 바꾼다. 실패하면 백업 값에 사유만 붙인다. */
export async function withLiveCore(snapshot: Snapshot, read: () => Promise<Record<string, any> | null> = readLiveCore): Promise<Snapshot> {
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

export async function readSnapshot(
  loggedIn: boolean,
  dependencies: ReadSnapshotDependencies = {}
) {
  let snapshot = snapshotJson as Snapshot
  let snapshotStale: string | null = null
  const branchReader = dependencies.readBranchSnapshot ?? readBranchSnapshot

  if (loggedIn) {
    try {
      const parsed = await branchReader()
      if (parsed && typeof parsed === 'object' && parsed.sections) {
        snapshot = parsed as Snapshot
      } else {
        snapshotStale = '저장소 파일 형식이 예상과 다름'
      }
    } catch (error) {
      snapshotStale = error instanceof Error ? error.message : String(error)
    }
  }
  let filled = guardCoreTeamActorExclusion(fillMissingSections(snapshot))
  if (loggedIn) filled = await withLiveCore(filled, dependencies.readLiveCore ?? readLiveCore)
  return { snapshot: filled, snapshotStale }
}

export const domainTargets = [
  ['보이스 컬러', 'https://voice.acttub.com/'],
  ['내 연기 캐릭터', 'https://acti.acttub.com/'],
  ['링크 허브', 'https://link.acttub.com/'],
  ['나만의 독백', 'https://mono.acttub.com/'],
  ['명대사 월드컵', 'https://pick.acttub.com/'],
  ['이 대사 어느 무대', 'https://stage.acttub.com/'],
  ['대본 리딩', 'https://read.acttub.com/input'],
  ['개인 사이트', 'https://coo001.com/'],
] as const

/**
 * 카드마다 "여기서 더 자세히 본다" 로 나가는 주소.
 *
 * 이 화면의 숫자는 전부 집계다 — 원본은 바깥 도구에 있다. 어떤 숫자가 이상해
 * 보일 때 어디로 가야 하는지를 카드마다 찾아 헤매지 않게 한곳에 모아 둔다.
 *
 * ⚠️ 여기 들어가는 건 **주소뿐**이다. 토큰·비밀값은 넣지 않는다 — 로그인은
 * 각 서비스가 알아서 시킨다.
 */
export const SOURCE = {
  // 서브프로젝트 → 코어 클릭의 원본. 화면 숫자는 이 시트의 '요약' 탭 집계다.
  funnelSheet:
    'https://docs.google.com/spreadsheets/d/1fIbdOEpOxJh4dkvCjmQvdEiiCeJUAmF8X8HVxNg6JD0/edit',
  // 1차 배우 검증 설문 응답 원본(연락처 열 포함 — 화면에는 안 싣는 것들이 있다)
  reviewSheet:
    'https://docs.google.com/spreadsheets/d/1dTEJSqGXD63g_ouGuRt9oLZ-6D08K77keP5UfKU7YKc/edit',
  // GA4 는 숫자 속성 ID 를 여기 두지 않았다 — 마지막으로 본 속성으로 열린다.
  ga4: 'https://analytics.google.com/analytics/web/',
  // 로그인한 계정의 조직으로 열린다.
  amplitude: 'https://app.amplitude.com/',
  // Firebase 앱(GA4 앱 속성 545791576) — 앱 이벤트의 원본. 속성 ID 를 박아 두어 바로 그 속성으로 열린다.
  firebaseGa4: 'https://analytics.google.com/analytics/web/#/p545791576/reports/intelligenthome',
  // :account 는 Cloudflare 대시보드가 로그인 계정으로 알아서 채운다.
  cloudflare: 'https://dash.cloudflare.com/?to=/:account/web-analytics',
  vercel: 'https://vercel.com/coo001s-projects',
  // 광고를 인스타 앱에서 만들었으니 성과도 거기서 본다 — 광고 관리자로 보내면
  // 같은 광고가 다른 이름·다른 화면으로 나와 대조가 안 된다.
  metaAds:
    'https://www.instagram.com/ad_tools/?context=main_navigation&flow_id=76d72d34-fb3d-4045-b4f0-d7b6cacaf043',
  deploy: 'https://github.com/acttub/acttub-platform/actions/workflows/deploy.yml',
  jiraBoard: 'https://hiws99.atlassian.net/jira/software/projects/SOMA/boards/34',
  // Search Console 은 도메인 속성(sc-domain:acttub.com, 2026-09-23 등록)이다 — resource_id 로 그 속성이 바로 열린다.
  searchConsole: 'https://search.google.com/search-console?resource_id=sc-domain%3Aacttub.com',
  // 네이버는 공개 API 가 없어 숫자를 못 가져온다 — 소유확인·수집 현황은 콘솔에서 본다.
  playConsole: 'https://play.google.com/console/u/0/developers/6519022849653292335/download-reports/statistics',
  naverSearchAdvisor: 'https://searchadvisor.naver.com/console/board',
  health: 'https://acttub.com/health',
  consents: 'https://acttub.com/v2/consents/documents',
} as const

/** Vercel 프로젝트 한 개의 화면. 탭까지 지정해야 원하는 곳에서 열린다. */
export function vercelProject(name: string, tab: 'analytics' | 'deployments') {
  return `${SOURCE.vercel}/${name}/${tab}`
}

/**
 * 토큰마다 갱신하는 화면이 다르다. 이름으로 고르고, 모르는 이름이면 링크를
 * 걸지 않는다 — 엉뚱한 데로 보내느니 없는 편이 낫다.
 */
export function tokenSource(name: unknown): string | null {
  const text = String(name ?? '')
  if (text.includes('GitHub')) return 'https://github.com/settings/tokens'
  if (text.includes('Vercel')) return 'https://vercel.com/account/tokens'
  if (text.includes('Cloudflare')) return 'https://dash.cloudflare.com/profile/api-tokens'
  if (text.includes('Meta') || text.includes('메타'))
    return 'https://business.facebook.com/settings/system-users'
  return null
}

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

// 두 검사는 사용자가 닿는 공개 주소(터널·DNS 포함)가 살아 있는지 본다. 내부망(ACTTUB_API_BASE)으로 부르면 터널이 끊겨도 초록이다.
async function probeHealth(): Promise<HealthProbe> {
  const result = await fetchWithTimeout(SOURCE.health)
  let model: string | null = null
  if (result.response) {
    try {
      const body = await result.response.json()
      if (body && typeof body.model === 'string') model = body.model
    } catch {
      // 상태코드와 응답시간은 유효하다. JSON 형식 오류만 model을 비운다.
    }
  }
  return {
    status: result.response?.status ?? null,
    ms: result.ms,
    error: result.error,
    model,
  }
}

async function probeConsents(): Promise<ConsentProbe> {
  const result = await fetchWithTimeout(SOURCE.consents)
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

export async function runLiveProbes(loggedIn: boolean) {
  let domains: Probe[] = []
  let health: HealthProbe = { status: null, ms: null, error: null, model: null }
  let consents: ConsentProbe = { status: null, error: null, documents: [] }

  if (loggedIn) {
    const [domainResults, healthResult, consentResult] = await Promise.all([
      Promise.all(domainTargets.map(([label, target]) => probeDomain(label, target))),
      probeHealth(),
      probeConsents(),
    ])
    health = healthResult
    consents = consentResult

    // acttub.com은 렌더당 최대 두 번만 호출한다. 코어 생존 행은 /health 응답을
    // 재사용하고, 별도의 루트 GET을 추가하지 않는다.
    const coreProbe: Probe = {
      label: 'acttub 코어',
      url: 'https://acttub.com/',
      status: health.status,
      ms: health.ms,
      error: health.error,
      sharedHealthProbe: true,
    }
    domains = [...domainResults.slice(0, 7), coreProbe, domainResults[7]]
  }
  return { domains, health, consents }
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

/** 단가. 분모가 0이면 "0원"이 아니라 아직 값이 없는 것이다. */
export function perUnit(total: unknown, units: unknown) {
  if (typeof total !== 'number' || typeof units !== 'number' || units <= 0) return '—'
  return won(total / units)
}

/**
 * Gemini 유료 표준 단가 — **출력** 1M 토큰당 USD.
 * 출처: https://ai.google.dev/gemini-api/docs/pricing (2026-08-01 확인)
 *
 * Pro 계열은 프롬프트가 200k 를 넘으면 단가가 뛴다 — 상수 하나로는 늘 틀린다.
 * 그래서 아예 안 넣는다. 여기 없는 모델은 0원이 아니라 '단가 미등록'으로 뜬다.
 */
export const GEMINI_OUTPUT_USD_PER_1M: Record<string, number> = {
  'gemini-3.6-flash': 7.5,
  'gemini-3.5-flash': 9,
  'gemini-3.5-flash-lite': 2.5,
  'gemini-2.5-flash': 2.5,
  'gemini-2.5-flash-lite': 0.4,
  'gemini-2.0-flash': 0.4,
  'gemini-2.0-flash-lite': 0.3,
}
/** 구글은 달러로 청구한다. 원은 감을 잡으려고 얹는 값이다. */
export const USD_KRW = 1443 // 2026-08-01 확인

/** 출력 토큰 → 원. 단가를 모르거나 토큰이 숫자가 아니면 null 이다 — 0원으로 뭉개지 않는다. */
export function outputCost(model: unknown, tokens: unknown): number | null {
  const usd = GEMINI_OUTPUT_USD_PER_1M[String(model ?? '')]
  if (usd === undefined || typeof tokens !== 'number') return null
  return (tokens / 1_000_000) * usd * USD_KRW
}

/** "단가를 모른다"와 "값이 안 왔다"는 다른 일이다 — '—' 하나로 뭉치면 원인을 못 찾는다. */
export function costCell(model: unknown, tokens: unknown) {
  if (GEMINI_OUTPUT_USD_PER_1M[String(model ?? '')] === undefined) return '단가 미등록'
  const cost = outputCost(model, tokens)
  return cost === null ? '—' : won(cost)
}

/**
 * 광고 이름은 게시물 본문 첫 줄이라 줄바꿈이 들어 있다 — 표에서는 한 줄로 만든다.
 * 앞의 'Instagram 게시물:' 은 스물한 개가 전부 같아 폭만 먹으므로 뗀다.
 */
export function adName(value: unknown) {
  return String(value ?? '')
    .replace(/\s+/g, ' ')
    .replace(/^Instagram 게시물:\s*/, '')
    .trim()
}

/** 비율 지표는 분모가 없으면 계산하지 않는다. 0처럼 보이면 판단을 그르친다. */
export function ratio(total: unknown, units: unknown): number | null {
  if (typeof total !== 'number' || typeof units !== 'number' || units <= 0) return null
  return total / units
}

/**
 * 게재 상태. ⚠️ `effective_status` 만 보면 틀린다 — **Meta 는 기간이 끝나도
 * ACTIVE 로 남겨둔다.** 2026-08-01 실측에서 종료일이 지난 광고 다섯 건이
 * 전부 ACTIVE 였다. 그래서 일정을 먼저 보고, 끝났으면 상태와 무관하게 완료다.
 *
 * `노출 전` 은 추측이 아니라 노출 0 이라는 사실 그대로다. Meta 는 광고
 * 관리자 화면에 "준비 중" 을 보여주지만 그 상태를 API 로는 안 준다 —
 * PENDING_REVIEW 가 오는 걸 본 적이 없다. 그래서 심사 여부를 지어내지 않고
 * "아직 안 나갔다" 까지만 적는다.
 */
export function adStatus(row: any): string | null {
  const raw = typeof row?.effective_status === 'string' ? row.effective_status : ''
  const status = raw.trim()
  const now = Date.now()
  const end = Date.parse(String(row?.end_time ?? ''))
  const start = Date.parse(String(row?.start_time ?? ''))
  if (Number.isFinite(end) && end <= now) return '완료됨'
  if (Number.isFinite(start) && start > now) return '예약됨'
  if (!status) return null
  if (status === 'PENDING_REVIEW' || status === 'IN_PROCESS' || status === 'PREAPPROVED')
    return '심사중'
  if (status === 'PAUSED' || status.endsWith('_PAUSED')) return '꺼짐'
  if (status === 'ACTIVE') return Number(row?.impressions ?? 0) > 0 ? '게재중' : '노출 전'
  return raw
}

export function adDestination(value: unknown) {
  const destination = String(value ?? '')
  if (!destination) return '—'
  if (destination === 'WEBSITE') return '웹사이트'
  if (destination === 'INSTAGRAM_PROFILE') return '인스타 프로필'
  if (destination === 'UNDEFINED') return '미지정'
  return destination
}

export function monthDay(value: unknown) {
  if (typeof value !== 'string' || !value) return '—'
  const matched = value.match(/^\d{4}-(\d{2})-(\d{2})/)
  return matched ? `${Number(matched[1])}/${Number(matched[2])}` : '—'
}

export function dateTime(value: unknown) {
  if (typeof value !== 'string' && typeof value !== 'number') return '—'
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? String(value) : dateFormat.format(parsed)
}

export function elapsed(value: string) {
  const parsed = new Date(value)
  const diff = Math.max(0, Date.now() - parsed.getTime())
  if (Number.isNaN(diff)) return '시각 확인 필요'
  const minutes = Math.floor(diff / 60_000)
  if (minutes < 1) return '방금'
  if (minutes < 60) return `${minutes}분 전`
  const hours = Math.floor(minutes / 60)
  if (hours < 48) return `${hours}시간 전`
  return `${Math.floor(hours / 24)}일 전`
}

/** 시간 단위로 뭉갠 시각. 값이 없으면 "무렵"을 붙이지 않는다 —
 *  수집기가 아직 옛 스냅샷을 올려둔 동안 "— 무렵"이 뜨는 걸 막는다. */
export function hourish(value: unknown) {
  const text = dateTime(value)
  return text === '—' ? '—' : `${text} 무렵`
}

export const SERIES_COLORS = ['#3987e5', '#d95926', '#199e70', '#c98500', '#d55181', '#008300']

export const BASES = [
  { key: 'h24', label: '최근 24시간' },
  { key: 'd7', label: '최근 7일' },
  { key: 'all', label: '전체' },
] as const

export function serverAlarms(host: any): string[] {
  if (host.error) return [host.error]
  if (host.ok) return []
  return [host.http_status ? `HTTP ${host.http_status}` : '응답 이상']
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

export const CHANNEL_NAMES: Record<string, string> = {
  'hub-core': '링크 허브',
  acti: '내 연기 캐릭터',
  voice: '보이스 컬러',
  worldcup: '명대사 월드컵',
  stage: '이 대사 어느 무대',
  mono: '나만의 독백',
}

export const TEAM_ROUTINE = [
  { title: '스탠드업', when: '매일 14:15', days: [0, 1, 2, 3, 4, 5, 6], at: 14 * 60 + 15 },
  { title: '대면 작업', when: '화·목·일 14:00–18:00', days: [0, 2, 4], at: 14 * 60 },
] as const

export const EXPECTED_SECTIONS = ['core', 'amplitude', 'app', 'servers', 'edge', 'review', 'ai_usage', 'deploys', 'traffic', 'funnel', 'jira', 'tokens', 'aws_cost', 'seo']

export function shortDay(day: string) {
  return day.slice(5).replace('-', '.')
}

const nullableNumber = (value: unknown) => value == null ? null : Number(value)

export function parseSprintGoal(section: Section | undefined) {
  const raw = section?.ok ? section.data?.sprint_goal : null
  if (!raw || typeof raw !== 'object') return null

  return {
    sprint: String(raw.sprint ?? ''),
    start: String(raw.start ?? ''),
    end: String(raw.end ?? ''),
    targets: {
      dau: Number(raw.targets?.dau),
      wau: Number(raw.targets?.wau),
      coach_sessions: Number(raw.targets?.coach_sessions),
    },
    basis_date: String(raw.basis_date ?? ''),
    dau: nullableNumber(raw.dau),
    wau: nullableNumber(raw.wau),
    coach_sessions: nullableNumber(raw.coach_sessions),
    daily: Array.isArray(raw.daily)
      ? raw.daily.map((row: any) => ({
          date: String(row.date ?? ''),
          dau: nullableNumber(row.dau),
          wau: nullableNumber(row.wau),
          coach_sessions_cum: nullableNumber(row.coach_sessions_cum),
        }))
      : [],
  }
}

export function derive(snapshot: Snapshot) {
  const incomingSections = snapshot?.sections && typeof snapshot.sections === 'object'
    ? snapshot.sections
    : {}
  const sections = Object.fromEntries(
    EXPECTED_SECTIONS.map((name) => [
      name,
      incomingSections[name] ?? { ok: false, error: '스냅샷에 이 구역이 없다', data: null },
    ])
  ) as Record<string, Section>
  for (const [name, section] of Object.entries(incomingSections)) sections[name] = section

  function sectionData(name: string) {
    const data = sections[name]?.data
    return data && typeof data === 'object' ? data : {}
  }

  const core = sectionData('core')
  const amplitude = sectionData('amplitude')
  const app = sectionData('app')
  const sprintGoal = parseSprintGoal(sections.core)
  const servers = sectionData('servers')
  const edge = sectionData('edge')
  const review = sectionData('review')
  const aiUsage = sectionData('ai_usage')
  const deploys = sectionData('deploys')
  const traffic = sectionData('traffic')
  const funnel = sectionData('funnel')
  const jira = sectionData('jira')
  const tokens = sectionData('tokens')
  const awsCost = sectionData('aws_cost')
  const ads = sectionData('ads')
  const adsAccountCtrRatio = ratio(ads.totals?.link_clicks, ads.totals?.impressions)
  const adsAverages = {
    linkCtr: adsAccountCtrRatio === null ? null : adsAccountCtrRatio * 100,
    cpc: ratio(ads.totals?.spend, ads.totals?.link_clicks),
  }

  /**
   * 그래프 색.
   *
   * dataviz 기본 카테고리 팔레트의 다크 1~6번을 이 사이트 표면색(#131316)에 대고
   * 검증기로 통과시킨 것이다 — 명도대역·채도·CVD 분리·대비 5개 항목 전부 PASS,
   * 최악 인접쌍 CVD ΔE 8.4(목표 8 이상). 순서는 고정이고 돌려쓰지 않는다.
   */


  const projectLabel = new Map<string, string>(
    (traffic.pageviews ?? []).map((row: any) => [row.name, row.label ?? row.name])
  )

  // ── 일별 추이 ────────────────────────────────────────────────
  // 계측이 07-20 에 시작돼 30일 창의 앞 20일이 통째로 0 이다. 그걸 그대로 그리면
  // 없던 트래픽이 폭발한 것처럼 보이므로, 값이 있는 구간만 잘라서 그린다.
  const dailyRows: any[] = Array.isArray(traffic.daily) ? traffic.daily : []
  const dayKeys = [...new Set(dailyRows.map((row) => String(row.timestamp).slice(0, 10)))].sort()
  const firstLiveDay = dailyRows
    .filter((row) => Number(row.pageviews) > 0)
    .map((row) => String(row.timestamp).slice(0, 10))
    .sort()[0]
  const chartDays = firstLiveDay ? dayKeys.filter((day) => day >= firstLiveDay) : []

  const seriesByProject = new Map<string, Map<string, number>>()
  for (const row of dailyRows) {
    const day = String(row.timestamp).slice(0, 10)
    if (!seriesByProject.has(row.project)) seriesByProject.set(row.project, new Map())
    seriesByProject.get(row.project)!.set(day, Number(row.pageviews) || 0)
  }

  const trendSeries = [...seriesByProject.entries()]
    .map(([name, points]) => ({
      name,
      label: projectLabel.get(name) ?? name,
      values: chartDays.map((day) => points.get(day) ?? 0),
    }))
    .filter((series) => series.values.some((value) => value > 0))
    .sort((a, b) => b.values.reduce((s, v) => s + v, 0) - a.values.reduce((s, v) => s + v, 0))
    .slice(0, SERIES_COLORS.length)
    .map((series, index) => ({ ...series, color: SERIES_COLORS[index] }))

  const trendMax = Math.max(1, ...trendSeries.flatMap((series) => series.values))
  const TREND = { w: 720, h: 240, left: 46, right: 96, top: 14, bottom: 26 }
  const plotW = TREND.w - TREND.left - TREND.right
  const plotH = TREND.h - TREND.top - TREND.bottom
  const stepX = chartDays.length > 1 ? plotW / (chartDays.length - 1) : 0

  function trendX(index: number) {
    return TREND.left + index * stepX
  }
  function trendY(value: number) {
    return TREND.top + plotH - (value / trendMax) * plotH
  }
  function trendPath(values: number[]) {
    return values.map((v, i) => `${i === 0 ? 'M' : 'L'}${trendX(i).toFixed(1)},${trendY(v).toFixed(1)}`).join(' ')
  }

  // y축 눈금 3개 (0 · 중간 · 최대)
  const trendTicks = [0, Math.round(trendMax / 2), trendMax]
  // x축은 처음·중간·끝만 — 날짜를 다 찍으면 겹친다
  const trendDayTicks = chartDays.length
    ? [...new Set([0, Math.floor((chartDays.length - 1) / 2), chartDays.length - 1])]
    : []


  // ── 7일 페이지뷰 막대 ─────────────────────────────────────────
  const weekBars = (traffic.pageviews ?? [])
    .filter((row: any) => typeof row.pageviews_7d === 'number')
    .sort((a: any, b: any) => b.pageviews_7d - a.pageviews_7d)
  const weekMax = Math.max(1, ...weekBars.map((row: any) => row.pageviews_7d))

  // ── 채널별 유입 막대 ──────────────────────────────────────────
  const channelBars = (funnel.clicks ?? [])
    .filter((row: any) => Number(row.total) > 0)
    .sort((a: any, b: any) => b.total - a.total)
  const channelMax = Math.max(1, ...channelBars.map((row: any) => Number(row.total)))

  // ── 상단 요약 ────────────────────────────────────────────────
  const yesterdayClicks = sections.funnel.ok ? funnel.click_totals?.yesterday ?? null : null
  const coreMetrics: any[] = sections.core?.ok ? core.metrics ?? [] : []
  const coreSignup = coreMetrics.find((row) => row.label === '가입자') ?? null
  const coreSession = coreMetrics.find((row) => row.label === '연습 세션') ?? null
  const dailyActive = sections.core?.ok && Array.isArray(core.daily_active)
    ? core.daily_active.map((row: any) => ({
        date: String(row?.date ?? ''),
        active: Number(row?.active) || 0,
        active_real: Number(row?.active_real) || 0,
        active_app_real: Number.isFinite(row?.active_app_real) ? row.active_app_real : null,
        // 가입 기기는 수집기에서 '앱' 아니면 '웹' 둘뿐이라 전체에서 앱을 빼면 웹이다.
        active_web_real: Number.isFinite(row?.active_app_real)
          ? (Number(row?.active_real) || 0) - row.active_app_real
          : null,
        coach_real: Number.isFinite(row?.coach_real) ? row.coach_real : null,
        signups: Number(row?.signups) || 0,
        signups_real: Number(row?.signups_real) || 0,
        signups_app_real: Number.isFinite(row?.signups_app_real) ? row.signups_app_real : null,
        returning: Number(row?.returning) || 0,
        returning_real: Number(row?.returning_real) || 0,
      }))
    : []
  /* 원본 시트·Meta 의 달력상 오늘과 코어의 구르는 24시간을 한 카드에 모은다.
     값이 아직 없는 옛 스냅샷에서는 0으로 만들지 않는다 — 다음 수집까지 '—'다. */
  const todayClicks = sections.funnel?.ok ? funnel.today_clicks ?? null : null
  const todayEvents = sections.funnel?.ok ? funnel.today_events ?? null : null
  const lastHour = sections.funnel?.ok ? funnel.last_hour ?? null : null
  const nowBasis = sections.funnel?.ok ? funnel.now_basis ?? null : null
  const adsToday = sections.ads?.ok ? ads.totals_today ?? null : null
  const nowCollectedAt = nowBasis?.computed_at ?? ads.today_fetched_at ?? snapshot.generated_at

  // 퍼널은 첫 칸(가입) 대비 비율로 그린다. 칸마다 사람 수라 합이 아니라 남은 수다.
  // 분석 기준 셋. 화면에서 라디오로 갈아끼운다(자바스크립트 없이 CSS 로).

  const coreFunnels: Record<string, any[]> = sections.core?.ok ? core.funnels ?? {} : {}
  /**
   * 퍼널 한 칸의 사람 수. 팀 계정을 뺀 `users_real` 이 기본이고, 그게 없는
   * 옛 스냅샷에서는 `users` 로 떨어진다 — 수집기가 먼저 살아나고 화면은
   * 배포돼야 바뀌므로 그 사이 값이 비면 안 된다.
   */
  function stepUsers(row: any): number {
    const real = Number(row?.users_real)
    return Number.isFinite(real) ? real : Number(row?.users) || 0
  }
  /**
   * 퍼널은 코호트라 첫 칸(가입)이 분모다. 0 이면 나눗셈을 피한다.
   *
   * ⚠️ 분자와 분모는 **같은 모집단**이어야 한다. 여기는 `stepUsers`(팀 뺀 값)를
   * 쓰므로 막대도 `stepUsers` 로 그린다. 팀 포함 값을 이 분모로 나누면 첫 칸이
   * 100% 를 넘는다 — 실제로 한 번 그렇게 냈다.
   */
  function funnelTop(rows: any[]) {
    return Math.max(1, stepUsers(rows?.[0]))
  }
  /**
   * 팀 제외가 실제로 걸린 스냅샷인가. 옛 스냅샷(수집기 배포 전, 또는 저장소를
   * 못 읽어 구운 화석으로 떨어졌을 때)에는 `users_real` 이 없어 `stepUsers` 가
   * 팀 포함 값으로 떨어진다 — 그때 "팀을 뺀 값"이라고 적으면 거짓말이 된다.
   */
  const hasTeamFilter =
    sections.core?.ok &&
    (coreFunnels.all ?? []).some((row: any) => Number.isFinite(Number(row?.users_real)))
  /** 기준(h24/d7/all) 안에서 단계 이름으로 사람 수를 꺼낸다. */
  function funnelStep(basis: string, step: string): number | null {
    const row = (coreFunnels[basis] ?? []).find((item: any) => item.step === step)
    return row ? stepUsers(row) : null
  }

  /* ── 요약이 답해야 하는 "몇 명" ────────────────────────────────
     전부 사람 수다. 클릭·세션 건수와 섞지 않는다. */
  /* 운영 DB 직결이 끊긴 동안 관리자 API 로 채우는데, 거기엔 단계별 퍼널이 없다
     (건수만 오고 사람 수가 아니라 안 만든다). 대신 이 둘은 사람 수 그대로 오므로
     퍼널이 비면 그걸로 떨어진다 — 정의가 같은 값이라 섞이지 않는다. */
  const asCount = (v: any) => (Number.isFinite(Number(v)) ? Number(v) : null)
  /** 코칭 세션을 한 번이라도 만든 사람 — "이 서비스를 쓴 사람"의 정의다. */
  const usedPeople = sections.core?.ok
    ? funnelStep('all', '연습 세션') ?? asCount(core.returning?.with_session)
    : null
  /** 그 분모. 가입만 하고 만 사람까지 포함한 수. */
  const signedUpPeople = sections.core?.ok
    ? funnelStep('all', '가입') ?? asCount(coreSignup?.total)
    : null
  /**
   * ⚠️ 아래 둘만 **달력상 어제**(한국 시각 0~24시)다. `metrics` 의 h24 는
   * 구르는 24시간 창이라 "어제"와 하루가 겹친다 — 요약에서 섞어 쓰지 않는다.
   */
  const signupsYesterday = sections.core?.ok
    ? core.signups_yesterday_real ?? core.signups_yesterday ?? null
    : null
  const activeYesterday = sections.core?.ok
    ? core.active_yesterday_real ?? core.active_yesterday ?? null
    : null
  /* 옛 스냅샷은 기기 집계 안에만 이 수를 넣었다. 관리자 API 로 채우는 지금은
     기기 집계 자체가 없고 코어 최상위에 온다 — 둘 다 받는다. */
  const teamExcluded = sections.core?.ok
    ? core.devices?.team_excluded ?? core.team_excluded ?? null
    : null
  const reviewCounts = sections.review?.ok ? review.counts ?? null : null
  // 서버는 한 대만 죽는 일이 흔해서, 카드 제목에 몇 대가 성한지 적는다.
  const serverHosts: any[] = sections.servers?.ok ? servers.hosts ?? [] : []

  const serverBad = serverHosts.filter((host) => serverAlarms(host).length > 0).length
  // 옛 스냅샷에는 gap_stated 가 없다. 그때 "0건"으로 읽어 빨갛게 칠하면
  // 수집이 안 된 것을 장애로 오인하게 된다.
  // 옛 스냅샷은 gap_stated 가 숫자였다. 지금은 기준별 객체다 — 둘 다 받는다.
  const gapAll =
    typeof core.gap_stated === 'number'
      ? core.gap_stated
      : typeof core.gap_stated?.all === 'number'
        ? core.gap_stated.all
        : null
  // ── 인스타·메타에서 온 유입 ─────────────────────────────────────
  // ⚠️ 광고분만 따로 셀 수 없다. referrer 로는 오가닉과 광고가 같은 호스트로
  // 들어온다(l.instagram.com 은 게시물·프로필·광고 링크가 모두 쓴다).
  // 가르려면 광고 링크에 전용 채널/UTM 을 달거나 Meta Ads 자격증명이 필요하다.
  const META_HOSTS = ['instagram.com', 'l.instagram.com', 'm.facebook.com', 'facebook.com']
  const metaByProject = new Map<string, { project: string; total: number; hosts: Map<string, number> }>()
  for (const row of (sections.traffic.ok ? traffic.referrers_7d ?? [] : []) as any[]) {
    if (!META_HOSTS.includes(row.referrer)) continue
    const entry = metaByProject.get(row.project) ?? { project: row.project, total: 0, hosts: new Map() }
    entry.total += Number(row.pageviews) || 0
    entry.hosts.set(row.referrer, (entry.hosts.get(row.referrer) ?? 0) + (Number(row.pageviews) || 0))
    metaByProject.set(row.project, entry)
  }
  const metaRows = [...metaByProject.values()].sort((a, b) => b.total - a.total)
  const metaTotal = metaRows.reduce((sum, row) => sum + row.total, 0)
  const trafficTotal7d = (sections.traffic.ok ? traffic.referrers_7d ?? [] : []).reduce(
    (sum: number, row: any) => sum + (Number(row.pageviews) || 0),
    0
  )

  // ── acttub 코어로 들어오는 경로 ─────────────────────────────────
  // 숫자가 네 군데(시트·엣지·GA4·DB)에 흩어져 있어 "얼마나 들어오나"를 한눈에
  // 볼 수가 없었다. 한 장에 모으되 **출처가 다르면 다르다고 적는다** — 클릭·
  // 순방문·세션·가입은 세는 단위가 달라 그대로 빼면 안 된다.

  const inflowRoutes = (sections.funnel?.ok ? funnel.clicks ?? [] : [])
    .filter((row: any) => Number(row.total) > 0)
    .sort((a: any, b: any) => Number(b.yesterday) - Number(a.yesterday))
  const inflowTotals = sections.funnel?.ok ? funnel.click_totals ?? null : null
  const inflowTop = Math.max(1, ...inflowRoutes.map((row: any) => Number(row.yesterday) || 0))
  const edgeYesterday = sections.edge?.ok ? edge.yesterday?.devices ?? null : null
  const coreGa4 = (sections.funnel?.ok ? funnel.visits ?? [] : []).find(
    (row: any) => row.host === 'acttub.com'
  )

  /**
   * 서브프로젝트 하나를 세 이름으로 부른다 — 시트 '이벤트' 탭은 저장소명(`line-quiz`),
   * '유입' 탭은 채널명(`stage`), GA4 는 호스트다. 셋을 여기서 한 줄로 묶어야
   * "여기 몇 명 왔고 몇 명이 코어로 갔나"를 한 행으로 읽을 수 있다.
   *
   * ⚠️ 표시 이름을 `projectLabel` 로 대신하지 않는다. 그건 Vercel 프로젝트명 기준이라
   * 이벤트 탭의 `voice-color` 와 Vercel 의 `voice-color-app` 이 어긋나 빈칸이 된다.
   * ⚠️ 채널 `otr`·`filmmakers` 는 외부 유입처지 서브프로젝트가 아니라 여기 없다.
   *
   * `cookieless` 는 그 앱이 쿠키 없이 돌아 **원래부터** GA4 방문자에 안 잡힌다는 뜻이다.
   * "GA4 를 못 읽었다"와 구분해야 한다 — 안 그러면 수집 실패가 정상 상태로 보인다.
   * 쿠키 없는 앱이라도 시트로 `visit`(세션당 1건)을 보내면 그 숫자를 대신 쓴다 —
   * 다만 출처가 GA4 가 아니므로 화면에 그렇게 적는다.
   */
  const SUBPROJECT_FUNNEL_MAP = [
    { project: 'voice-color', channel: 'voice', host: 'voice.acttub.com', label: '보이스 컬러', cookieless: true },
    { project: 'acti', channel: 'acti', host: 'acti.acttub.com', label: '내 연기 캐릭터', cookieless: false },
    { project: 'line-quiz', channel: 'stage', host: 'stage.acttub.com', label: '이 대사 어느 무대', cookieless: false },
    { project: 'my-monologue', channel: 'mono', host: 'mono.acttub.com', label: '나만의 독백', cookieless: false },
    { project: 'pick', channel: 'worldcup', host: 'pick.acttub.com', label: '명대사 월드컵', cookieless: false },
    { project: 'read', channel: 'read', host: 'read.acttub.com', label: '대본 리딩', cookieless: true },
    { project: 'link-hub', channel: 'hub-core', host: 'link.acttub.com', label: '링크 허브', cookieless: false },
  ] as const

  const subprojectVisitsError = sections.funnel?.ok ? funnel.visits_error ?? null : null

  const subprojectFunnelRows = SUBPROJECT_FUNNEL_MAP.map((item) => {
    const visit = (funnel.visits ?? []).find((row: any) => row.host === item.host)
    /* 쿠키 없이 도는 앱은 GA4 가 사람을 못 세지만 방문 자체가 없는 건 아니다 —
       그 앱들이 시트로 보내는 `visit` 은 세션당 1건이라 그게 곧 방문 수다.
       GA4 값과 같은 칸에 넣되 **출처는 따로 표시한다**(열 머리글은 GA4 기준이다).

       ⚠️ `cookieless` 앱에만 쓴다. 쿠키를 쓰는 앱에서 GA4 행이 비는 건 수집이
       실패했다는 뜻이라, 거기에 시트 숫자를 채우면 고장이 정상으로 보인다. */
    const sheetVisit = item.cookieless
      ? (funnel.events ?? []).find(
          (row: any) => row.project === item.project && row.event === 'visit'
        )
      : undefined
    const landing = (funnel.events ?? []).find(
      (row: any) => row.project === item.project && row.event === 'landing_view'
    )
    /* voice 는 `landing_view` 를 세션당 1회만 쏘고 두 번째부터는 `landing_view_again`
       으로 따로 센다(그 앱 README: 재시도 횟수 = 본 이벤트 + `_again`). 시트가 이걸
       `원시 카운트`로 표시해 와서 그대로 두면 분모만 작아져 전환이 부풀려진다.
       `_again` 이 있는 앱은 둘을 더해 코어 클릭과 같은 발생 횟수로 맞춘다. */
    const landingAgain = (funnel.events ?? []).find(
      (row: any) => row.project === item.project && row.event === 'landing_view_again'
    )
    const sumLanding = (key: 'yesterday' | 'seven_days') =>
      (Number(landing?.[key]) || 0) + (Number(landingAgain?.[key]) || 0)
    const click = (funnel.clicks ?? []).find((row: any) => row.channel === item.channel)
    const coreClicksSevenDays = Number(click?.seven_days) || 0
    const landingSevenDays = landing ? sumLanding('seven_days') : null

    /* 방문자 칸이 비는 이유가 셋이라 화면에서 서로 다른 말을 해야 한다:
       GA4 수집 실패(읽지 못함) · 쿠키 없이 도는 앱(쿠키 없음) · 그 외(—).
       셋을 한 라벨로 뭉치면 수집이 끊긴 날에도 표가 태연해 보인다. */
    const visitorsState = visit
      ? 'ok'
      : sheetVisit
        ? 'sheet'
        : subprojectVisitsError
          ? 'error'
          : item.cookieless
            ? 'cookieless'
            : 'missing'

    /* read 처럼 랜딩이 "방문당 1회"로 세어지는 앱은 코어 클릭(발생 횟수)과 단위가
       달라 나누면 전환이 부풀려진다(같은 사람이 두 번 누르면 100% 를 넘길 수도 있다).
       단위가 어긋나면 숫자를 만들지 않는다. */
    const conversionComparable = landing?.counting !== '세션 1회 집계'

    return {
      ...item,
      visitorsState,
      visitorsYesterday: visit
        ? Number(visit.yesterday_users) || 0
        : sheetVisit
          ? Number(sheetVisit.yesterday) || 0
          : null,
      visitorsSevenDays: visit
        ? Number(visit.seven_days_users) || 0
        : sheetVisit
          ? Number(sheetVisit.seven_days) || 0
          : null,
      landingYesterday: landing ? sumLanding('yesterday') : null,
      landingSevenDays,
      landingCounting: landing?.counting,
      coreClicksYesterday: Number(click?.yesterday) || 0,
      coreClicksSevenDays,
      coreConversion:
        conversionComparable && landingSevenDays && landingSevenDays > 0
          ? Math.round((coreClicksSevenDays / landingSevenDays) * 100)
          : null,
    }
  }).sort((a, b) => b.coreClicksSevenDays - a.coreClicksSevenDays)

  /**
   * 서브프로젝트에 광고로 온 몫. GA4 의 sessionMedium 축으로만 갈린다.
   *
   * ⚠️ paid 가 0 이라고 광고를 안 돌린 게 아니다 — 부스트 화면의 웹사이트 주소에
   * UTM 을 안 넣으면 organic·referral 로 섞여 들어온다. **Meta 는 광고의 목적지
   * URL 을 API 로 주지 않으므로**(부스트로 만든 크리에이티브는 링크 필드를 안
   * 연다) UTM 이 붙었는지 확인할 수 있는 자리는 여기뿐이다.
   */
  /**
   * 광고 링크(utm_campaign)별로 어느 서비스까지 갔는지. 위 표가 못 하는 걸 한다 —
   * 매체가 paid 라도 그 세션이 **어느 광고에서 출발했는지**는 캠페인 축에만 있다.
   *
   * 캠페인 = 서브프로젝트 키(stage·voice·acti…)라, 캠페인과 호스트가 같으면
   * 광고가 보낸 곳에 그대로 도착한 것이고, 다르면 거기서 더 흘러간 것이다.
   */
  const paidCampaignRows = (sections.funnel?.ok ? funnel.campaigns ?? [] : []) as any[]

  /**
   * 회차(utm_content)까지 있으면 그걸 쓰고, 없으면 캠페인 단위로 떨어진다.
   * 둘은 같은 값을 다른 잘기로 본 것이라 표를 둘로 나누면 합계가 두 번 보인다.
   */
  const paidContentRows = (sections.funnel?.ok ? funnel.contents ?? [] : []) as any[]
  const adReachRows = paidContentRows.length > 0 ? paidContentRows : paidCampaignRows
  const adReachHasContent = paidContentRows.length > 0

  /**
   * GA4 의 utm_campaign·utm_content 에는 **Meta 의 캠페인 ID·광고 ID 가 들어온다** —
   * ad-link.py 가 넣는 서브프로젝트 키가 아니다(부스트 링크에 Meta 동적 파라미터가
   * 붙는다). 숫자 ID 를 그대로 두면 어느 광고인지 못 읽으니 광고 목록으로 이름을
   * 찾아 붙인다. 못 찾으면 ID 를 그대로 보여준다 — 조용히 빈칸으로 두지 않는다.
   */
  const adNameById = new Map<string, string>()
  const campaignNameById = new Map<string, string>()
  for (const row of (sections.ads?.ok ? ads.ads ?? [] : []) as any[]) {
    if (row?.ad_id) adNameById.set(String(row.ad_id), adName(row.ad_name))
    if (row?.campaign_id) campaignNameById.set(String(row.campaign_id), adName(row.campaign_name))
  }
  const labelCampaign = (value: unknown) =>
    campaignNameById.get(String(value ?? '')) ?? String(value ?? '—')
  const labelContent = (value: unknown) =>
    adNameById.get(String(value ?? '')) ?? String(value ?? '—')

  /**
   * 광고 매체 판정. 수집기의 is_paid_medium 과 **같은 규칙이어야 한다** —
   * 한쪽만 exact match 로 두면 paid_social 같은 값에서 두 표의 합이 어긋난다.
   */
  function isPaidMedium(value: unknown) {
    return String(value ?? '')
      .toLowerCase()
      .split(/[^a-z0-9]+/)
      .some((token) => token === 'paid' || token === 'cpc' || token === 'ppc')
  }

  const paidByHost = (() => {
    const byHost = new Map<string, { host: string; total: number; paid: number }>()
    for (const row of (sections.funnel?.ok ? funnel.mediums ?? [] : []) as any[]) {
      const host = String(row?.host ?? '')
      if (!host) continue
      const sessions = Number(row?.seven_days_sessions ?? 0) || 0
      const entry = byHost.get(host) ?? { host, total: 0, paid: 0 }
      entry.total += sessions
      if (isPaidMedium(row?.medium)) entry.paid += sessions
      byHost.set(host, entry)
    }
    return [...byHost.values()].sort((a, b) => b.total - a.total)
  })()

  /** 일자별. 광고를 켜고 끈 날 실제로 움직였는지는 두 점(어제·7일)으로는 안 보인다. */
  const dailySessions = (() => {
    const byDate = new Map<string, { date: string; total: number; paid: number }>()
    for (const row of (sections.funnel?.ok ? funnel.daily ?? [] : []) as any[]) {
      const date = String(row?.date ?? '')
      if (!date) continue
      const sessions = Number(row?.sessions ?? 0) || 0
      const entry = byDate.get(date) ?? { date, total: 0, paid: 0 }
      entry.total += sessions
      if (isPaidMedium(row?.medium)) entry.paid += sessions
      byDate.set(date, entry)
    }
    return [...byDate.values()].sort((a, b) => (a.date < b.date ? 1 : -1))
  })()

  /** 신규·재방문. 광고가 새 사람을 데려오는지, 아는 사람에게 또 보여주는지. */
  const newReturning = (() => {
    const byHost = new Map<string, { host: string; fresh: number; back: number }>()
    for (const row of (sections.funnel?.ok ? funnel.new_returning ?? [] : []) as any[]) {
      const host = String(row?.host ?? '')
      if (!host) continue
      const sessions = Number(row?.seven_days_sessions ?? 0) || 0
      const entry = byHost.get(host) ?? { host, fresh: 0, back: 0 }
      if (String(row?.kind ?? '').toLowerCase().startsWith('new')) entry.fresh += sessions
      else if (String(row?.kind ?? '').toLowerCase().startsWith('return')) entry.back += sessions
      byHost.set(host, entry)
    }
    return [...byHost.values()]
      .filter((row) => row.fresh + row.back > 0)
      .sort((a, b) => b.fresh + b.back - (a.fresh + a.back))
  })()

  // ── 팀 일정 ────────────────────────────────────────────────────
  // 고정 일정은 팀 합의라 코드에 둔다(달력 연동이 없다). 스프린트만 Jira 에서
  // 온다 — 그래서 "다음 일정"과 "스프린트 남은 날"을 한 자리에서 본다.

  const seoulNow = new Date(
    new Date().toLocaleString('en-US', { timeZone: 'Asia/Seoul' })
  )
  const seoulDay = seoulNow.getDay()
  const seoulMinutes = seoulNow.getHours() * 60 + seoulNow.getMinutes()
  /** 오늘 남았으면 "오늘", 아니면 며칠 뒤인지. */
  function nextOccurrence(item: (typeof TEAM_ROUTINE)[number]) {
    for (let ahead = 0; ahead < 8; ahead++) {
      const day = (seoulDay + ahead) % 7
      if (!item.days.includes(day)) continue
      if (ahead === 0 && seoulMinutes >= item.at) continue
      return ahead === 0 ? '오늘' : ahead === 1 ? '내일' : `${ahead}일 뒤`
    }
    return '—'
  }
  const activeSprints: any[] =
    sections.jira?.ok && Array.isArray(jira.active_sprints)
      ? jira.active_sprints.filter(Boolean)
      : []
  function daysLeft(value: unknown) {
    if (typeof value !== 'string') return null
    const end = new Date(value)
    if (Number.isNaN(end.getTime())) return null
    return Math.ceil((end.getTime() - Date.now()) / 86_400_000)
  }

  const gapStated = gapAll
  const urgentToken = sections.tokens.ok
    ? [...(tokens.items ?? [])].sort((a: any, b: any) => a.days_remaining - b.days_remaining)[0] ?? null
    : null

  // ── 지금 이상한 것만 모은다 ─────────────────────────────────────
  // 첫 화면에서 "볼 게 있나 없나"를 한 칸으로 답하고, 인프라 묶음은 이게
  // 비어 있지 않을 때만 저절로 열린다. 평소엔 접힌 채로 둔다.
  // external_operations 의 상태는 pending / running / succeeded / failed 다.
  // pending·running 은 지금 돌고 있는 정상 상태라 알람이면 안 된다 — 실제로
  // analyze 가 도는 중에 "이상 1건"이 떠서 인프라 묶음이 열렸다.
  const ops: any[] = sections.core?.ok ? core.operations ?? [] : []
  const opCount = (rows: any[]) => rows.reduce((sum, row) => sum + Number(row.count || 0), 0)
  const failedOps = ops.filter((row: any) => row.status === 'failed')
  // 누적 실패는 표와 힌트에 남기되, 알람은 지금 대응할 최근 24시간 실패만 본다.
  const recentFailedOps = ops.filter(
    (row: any) => row.status === 'failed' && typeof row.h24 === 'number' && row.h24 > 0
  )
  const runningOps = ops.filter((row: any) => row.status === 'pending' || row.status === 'running')
  function joinHint(parts: Array<string | null>) {
    return parts.filter(Boolean).join(' · ')
  }
  const productHint = sections.core?.ok
    ? joinHint([
        `놓친 생각 말함 ${count(gapStated)}`,
        `7일 활동 ${count(core.active_7d)}명`,
        core.turns ? `평균 ${core.turns.avg}턴` : null,
      ])
    : '미연결'
  /* 광고 지출도 가입자도 여기 넣지 않는다. 광고는 광고 칸이 말하고, 가입은
     요약 타일이 **달력상 어제** 기준으로 말한다 — 여기에 24시간 가입을 같이
     띄우면 한 화면에 서로 다른 가입자 수가 둘 뜬다(26 과 28). 유입 칸은
     "얼마나 왔나"만 말한다. */
  const reachHint = joinHint([
    sections.edge?.ok && edge.yesterday ? `어제 코어 사람 ${count(edge.yesterday.devices)}` : null,
    yesterdayClicks === null ? null : `코어 클릭 ${count(yesterdayClicks)}`,
  ]) || '미연결'
  /** 수집기가 준 모양을 믿지 않는다 — 여기서 터지면 대시보드 전체가 빈 화면이 된다. */
  const aiRows: any[] = Array.isArray(aiUsage.series) ? aiUsage.series.filter(Boolean) : []
  const aiUnpriced = aiRows.filter(
    (row) => GEMINI_OUTPUT_USD_PER_1M[String(row.model ?? '')] === undefined
  )
  /**
   * AI 비용 합계. 값을 매긴 행이 하나도 없으면 '0원'이 아니라 아직 모르는 것이고,
   * 단가를 모르는 모델이 섞였으면 합계가 실제보다 작다 — 그 사실을 '+' 로 남긴다.
   */
  function aiTotal(key: 'h24' | 'd7') {
    const costs = aiRows
      .map((row) => outputCost(row.model, row[key]))
      .filter((cost): cost is number => cost !== null)
    if (!costs.length) return '—'
    return won(costs.reduce((sum, cost) => sum + cost, 0)) + (aiUnpriced.length ? '+' : '')
  }
  const aiCost24 = aiTotal('h24')
  const aiCost7d = aiTotal('d7')
  const aiHint = joinHint([
    sections.core?.ok
      ? failedOps.length
        ? `실패 ${opCount(failedOps)}건`
        : runningOps.length
          ? `진행 중 ${opCount(runningOps)}건`
          : '실패 없음'
      : '미연결',
    // 접힌 채로도 돈은 보이게 한다 — 카드를 펴야 알 수 있으면 안 보는 것과 같다.
    sections.ai_usage?.ok ? `AI 24시간 ${aiCost24}` : null,
  ])
  const sprintIncomplete = activeSprints.every(
    (sprint) => typeof sprint?.incomplete === 'number'
  )
    ? activeSprints.reduce((sum, sprint) => sum + sprint.incomplete, 0)
    : null
  const sprintDays = activeSprints.map((sprint) => daysLeft(sprint?.end_date))
  const nearestSprintEnd = sprintDays.every((left) => left !== null)
    ? Math.min(...(sprintDays as number[]))
    : null
  const jiraHint = !sections.jira?.ok
    ? '미연결'
    : activeSprints.length === 0
      ? '스프린트 없음'
      : joinHint([
          `미완료 ${count(sprintIncomplete)}`,
          nearestSprintEnd === null
            ? '—'
            : nearestSprintEnd <= 0
              ? '오늘 마감'
              : `${nearestSprintEnd}일 남음`,
        ])

  // ── 개요 대시보드 ─────────────────────────────────────────────
  // 화면에서는 계산하지 않는다. 시안이 요구하는 모든 숫자·계열을 여기서 날짜축에
  // 맞춰 두면, 오래된 스냅샷이나 실패한 한 구역이 나머지 화면까지 깨뜨리지 않는다.
  const finite = (value: unknown): number | null =>
    typeof value === 'number' && Number.isFinite(value) ? value : null
  const rowsByDate = <T extends { date?: unknown }>(value: unknown): T[] =>
    (Array.isArray(value) ? value : [])
      .filter((row): row is T => Boolean(row) && typeof row.date === 'string' && row.date.length > 0)
      .sort((a, b) => String(a.date).localeCompare(String(b.date)))
  const sumKnown = (values: Array<number | null>): number | null => {
    const known = values.filter((value): value is number => value !== null)
    return known.length ? known.reduce((sum, value) => sum + value, 0) : null
  }
  const difference = (total: number | null, part: number | null): number | null =>
    total === null || part === null ? null : total - part
  const metricValue = (row: any, ...keys: string[]): number | null => {
    for (const key of keys) {
      const value = finite(row?.[key])
      if (value !== null) return value
    }
    return null
  }
  const funnelRows = (basis: 'all' | 'd7' | 'h24', platform: '앱' | '웹') => {
    const rows = core.funnels_by_platform?.[basis]?.[platform]
    return Array.isArray(rows)
      ? rows
          .filter(Boolean)
          .map((row: any) => ({ step: String(row.step ?? ''), users_real: finite(row.users_real) }))
      : []
  }
  const funnelValue = (rows: Array<{ step: string; users_real: number | null }>, step: string) =>
    rows.find((row) => row.step === step)?.users_real ?? null

  const overviewDaily = rowsByDate<any>(dailyActive)
  const generatedKstDate = (() => {
    const generated = new Date(snapshot.generated_at)
    if (Number.isNaN(generated.getTime())) return ''
    return new Date(generated.getTime() + 9 * 60 * 60 * 1_000).toISOString().slice(0, 10)
  })()
  const todayDate = typeof edge.today?.date === 'string' ? edge.today.date : generatedKstDate
  const completedDaily = todayDate
    ? overviewDaily.filter((row) => String(row.date) < todayDate)
    : overviewDaily
  const spark14 = completedDaily.slice(-14)
  const dailyAll = (row: any, key: string) => finite(row?.[key])
  const dailyApp = (row: any, key: string) => finite(row?.[`${key}_app_real`])
  const dailyWeb = (row: any, key: string) => difference(dailyAll(row, `${key}_real`), dailyApp(row, key))

  const platformAll = {
    app: funnelRows('all', '앱'),
    web: funnelRows('all', '웹'),
  }
  const platformD7 = {
    app: funnelRows('d7', '앱'),
    web: funnelRows('d7', '웹'),
  }
  const coachMetric = coreMetrics.find((row) => row?.label === '코치 대화') ?? null
  const appPlatforms = Array.isArray(app.platforms) ? app.platforms.filter(Boolean) : []
  const platformActive = (name: string) =>
    finite(appPlatforms.find((row: any) => String(row.platform).toLowerCase() === name.toLowerCase())?.active_7d)
  const platformSummary = [
    ['iOS', platformActive('iOS')],
    ['Android', platformActive('Android')],
  ].map(([name, value]) => `${name} ${count(value)}`).join(' · ')

  const edgeDays = rowsByDate<any>(edge.days).filter((row) => finite(row.devices) !== null)
  const edgeToday = edge.today && typeof edge.today === 'object' && finite(edge.today.devices) !== null
    ? edge.today
    : null
  const edgePast = todayDate
    ? edgeDays.filter((row) => String(row.date) < todayDate)
    : edgeDays
  const edgeSpark14 = edgePast.slice(-14)
  const yesterdayEdge = edgePast.at(-1)
  /* 핵심 지표는 최근 24시간이다(2026-09-10 최우영). 코어의 h24 는 덤프 시각
     (as_of) 앞 24시간이라 수집 시각보다 하루 가까이 늦을 수 있다 — 카드마다
     그 시각을 적는다. 스파크라인은 그대로 일별 14일이다. */
  const coreAsOf = kstParts(core.as_of)
  const h24Label = coreAsOf ? `24시간(${coreAsOf.month}/${coreAsOf.day} ${coreAsOf.time} 기준)` : '24시간'
  const platformH24 = {
    app: funnelRows('h24', '앱'),
    web: funnelRows('h24', '웹'),
  }
  /** as_of 앞 24시간(hoursAgo 만큼 앞당긴 창)에 코칭 세션을 만든 사람. 지표의 h24 는
   *  세션 건수라, 사람 수는 세션 목록(최근 1000건)에서 팀을 빼고 센다. */
  const activePeople = (platform: '앱' | '웹' | null, hoursAgo = 0): number | null => {
    const asOf = new Date(core.as_of ?? snapshot.generated_at).getTime()
    if (!sections.core?.ok || !Array.isArray(core.sessions) || Number.isNaN(asOf)) return null
    const end = asOf - hoursAgo * 60 * 60 * 1_000
    const start = end - 24 * 60 * 60 * 1_000
    const actors = new Set<string>()
    for (const row of core.sessions) {
      if (!row || row.is_team || (platform && row.platform !== platform)) continue
      const at = new Date(row.created_at).getTime()
      if (at > start && at <= end) actors.add(String(row.actor))
    }
    return actors.size
  }
  const signupsAll = metricValue(coreSignup, 'h24_real', 'h24')
  const signupsApp = funnelValue(platformH24.app, '가입')
  const signupsWeb = funnelValue(platformH24.web, '가입')
  const activeAll = activePeople(null)
  const activeApp = activePeople('앱')
  const activeWeb = activePeople('웹')
  const coachApp = funnelValue(platformH24.app, '코치 대화')
  const coachWeb = funnelValue(platformH24.web, '코치 대화')
  const gapH24 = finite(core.gap_stated?.h24)
  const gapD7 = finite(core.gap_stated?.d7)
  const gapTotal = typeof core.gap_stated === 'number'
    ? finite(core.gap_stated)
    : finite(core.gap_stated?.all)
  /* Cloudflare 는 날짜 버킷(UTC)뿐이라 수집기가 구르는 24시간(`edge.h24`)을 따로
     센다. 그 수집기가 배포되기 전 스냅샷에서는 오늘(UTC 0시부터)로 떨어진다. */
  const edgeH24 = edge.h24 && typeof edge.h24 === 'object' && finite(edge.h24.devices) !== null
    ? edge.h24
    : null
  const edgeDevices = edgeH24 ? finite(edgeH24.devices) : finite(edgeToday?.devices)
  const edgeDevicesPrev = edgeH24 ? finite(edgeH24.prev_devices) : null
  const edgeSub = `${edgeH24 ? '24시간' : '오늘 0시(UTC)부터'} · 어제 ${count(finite(yesterdayEdge?.devices))}`
  /* GA4 에는 구르는 24시간이 없다(실시간 API 는 30분뿐) — 앱 설치는 오늘 0시부터다. */
  const appEvent = (name: string) =>
    (Array.isArray(app.events) ? app.events : []).find((row: any) => row?.event === name)
  const appInstalls = finite(appEvent('first_open')?.today)
  const appRemovals = finite(appEvent('app_remove')?.today)
  const appInstalls7 = finite(app.installs?.first_open_7d)

  const kpis = [
    {
      label: '가입',
      all: {
        value: signupsAll,
        prev: null,
        sub: `${h24Label} · 앱 ${count(signupsApp)} · 웹 ${count(signupsWeb)} · 누적 ${count(metricValue(coreSignup, 'total_real', 'total'))}`,
        spark: spark14.map((row) => dailyAll(row, 'signups_real')),
      },
      app: {
        value: signupsApp,
        prev: null,
        sub: `${h24Label} · 앱 누적 ${count(funnelValue(platformAll.app, '가입'))}`,
        spark: spark14.map((row) => dailyApp(row, 'signups')),
      },
      web: {
        value: signupsWeb,
        prev: null,
        sub: `${h24Label} · 웹 누적 ${count(funnelValue(platformAll.web, '가입'))}`,
        spark: spark14.map((row) => dailyWeb(row, 'signups')),
      },
    },
    {
      label: '활성 사용자',
      all: {
        value: activeAll,
        prev: activePeople(null, 24),
        sub: `${h24Label} · 코칭 세션 만든 사람 · 앱 ${count(activeApp)} · 웹 ${count(activeWeb)}`,
        spark: spark14.map((row) => dailyAll(row, 'active_real')),
      },
      app: {
        value: activeApp,
        prev: activePeople('앱', 24),
        sub: `${h24Label} · 코칭 세션 만든 사람`,
        spark: spark14.map((row) => dailyApp(row, 'active')),
      },
      web: {
        value: activeWeb,
        prev: activePeople('웹', 24),
        sub: `${h24Label} · 코칭 세션 만든 사람`,
        spark: spark14.map((row) => dailyWeb(row, 'active')),
      },
    },
    {
      label: '코칭 대화',
      all: {
        value: metricValue(coachMetric, 'h24_real', 'h24'),
        prev: null,
        sub: `${h24Label} 세션 · 사람 앱 ${count(coachApp)} · 웹 ${count(coachWeb)} · 누적 ${count(metricValue(coachMetric, 'total_real', 'total'))}`,
        spark: [],
      },
      app: { value: coachApp, prev: null, sub: `${h24Label} 가입자 중 코치 대화까지 간 사람`, spark: [] },
      web: { value: coachWeb, prev: null, sub: `${h24Label} 가입자 중 코치 대화까지 간 사람`, spark: [] },
    },
    {
      label: '자기 문장',
      all: { value: gapH24, prev: null, sub: `${h24Label} · 7일 ${count(gapD7)} · 전체 ${count(gapTotal)} · 기말 증거 ④`, spark: [] },
      app: { value: gapH24, prev: null, sub: `${h24Label} · 앱·웹 합산`, spark: [] },
      web: { value: gapH24, prev: null, sub: `${h24Label} · 앱·웹 합산`, spark: [] },
    },
    {
      label: '웹 방문 기기',
      all: {
        value: edgeDevices,
        prev: edgeDevicesPrev,
        sub: `${edgeSub} · Cloudflare`,
        spark: edgeSpark14.map((row) => finite(row.devices)),
      },
      app: { value: null, prev: null, sub: '앱은 웹뷰가 없어 해당 없음', spark: [] },
      web: {
        value: edgeDevices,
        prev: edgeDevicesPrev,
        sub: edgeSub,
        spark: edgeSpark14.map((row) => finite(row.devices)),
      },
    },
    {
      label: '앱 설치',
      all: {
        value: appInstalls,
        prev: null,
        sub: `오늘 0시부터 첫 실행 · 7일 ${count(appInstalls7)} · 삭제 ${count(appRemovals)} · ${platformSummary}`,
        spark: [],
      },
      app: {
        value: appInstalls,
        prev: null,
        sub: `오늘 0시부터 첫 실행 · 7일 ${count(appInstalls7)} · 삭제 ${count(appRemovals)} · ${platformSummary}`,
        spark: [],
      },
      web: { value: null, prev: null, sub: '웹은 해당 없음', spark: [] },
    },
  ]

  const heroDateSet = new Set(overviewDaily.map((row) => String(row.date)))
  if (edgeToday?.date) heroDateSet.add(String(edgeToday.date))
  const heroDates = [...heroDateSet].sort().slice(-42)
  const coreByDate = new Map(overviewDaily.map((row) => [String(row.date), row]))
  const edgeByDate = new Map(
    [...edgeDays, ...(edgeToday ? [edgeToday] : [])].map((row) => [String(row.date), row])
  )
  const heroValues = (read: (coreRow: any, edgeRow: any) => number | null) =>
    heroDates.map((date) => read(coreByDate.get(date), edgeByDate.get(date)))
  // 활성 사용 = 분석 도구가 센 사람. 앱은 GA4(앱을 연 사용자), 웹은 Amplitude(이벤트를 남긴 사용자, apps/web 에만 붙어 있다). 팀 계정 포함.
  const appActiveByDate = new Map(rowsByDate<any>(app.active?.days).map((row) => [String(row.date), finite(row.users)]))
  const webActiveByDate = new Map(rowsByDate<any>(amplitude.active?.days).map((row) => [String(row.date), finite(row.users)]))
  const hero = {
    dates: heroDates,
    s13: sprintGoal?.start || null,
    // Meta API에는 정지 날짜 필드가 없어, 이 미결제 정지가 시작된 운영 기록을 쓴다.
    adstop: (ads.account?.status ?? ads.account_status ?? ads.status) === 3 ? '2026-09-06' : null,
    series: [
      { key: 'dev', name: '유입 · 방문 기기', axis: 'R', type: 'line', color: 'var(--web)', plat: 'web', values: heroValues((_coreRow, edgeRow) => finite(edgeRow?.devices)), on: true, dash: true },
      { key: 'visits', name: '유입 · 방문', axis: 'R', type: 'line', color: 'var(--web-bar)', plat: 'web', values: heroValues((_coreRow, edgeRow) => finite(edgeRow?.visits)), on: false, dash: true },
      { key: 'sign_app', name: '가입 · 앱', axis: 'L', type: 'bar', color: 'var(--app-bar)', plat: 'app', values: heroValues((coreRow) => dailyApp(coreRow, 'signups')), on: true, dash: false },
      { key: 'sign_web', name: '가입 · 웹', axis: 'L', type: 'bar', color: 'var(--web-bar)', plat: 'web', values: heroValues((coreRow) => dailyWeb(coreRow, 'signups')), on: true, dash: false },
      { key: 'use_app', name: '활성 사용 · 앱', axis: 'L', type: 'line', color: '#c7d2fe', plat: 'app', values: heroDates.map((date) => appActiveByDate.get(date) ?? null), on: true, dash: false },
      { key: 'use_web', name: '활성 사용 · 웹', axis: 'L', type: 'line', color: '#99f6e4', plat: 'web', values: heroDates.map((date) => webActiveByDate.get(date) ?? null), on: true, dash: false },
      // 세션 이용 = 그날 코칭 세션을 만든 사람(팀 제외). 앱·웹은 가입 기기 기준.
      { key: 'act_app', name: '세션 이용 · 앱', axis: 'L', type: 'line', color: 'var(--app)', plat: 'app', values: heroValues((coreRow) => dailyApp(coreRow, 'active')), on: true, dash: false },
      { key: 'act_web', name: '세션 이용 · 웹', axis: 'L', type: 'line', color: 'var(--web)', plat: 'web', values: heroValues((coreRow) => dailyWeb(coreRow, 'active')), on: true, dash: false },
      { key: 'ret', name: '재방문 활성', axis: 'L', type: 'line', color: 'var(--warn)', plat: 'all', values: heroValues((coreRow) => finite(coreRow?.returning_real)), on: false, dash: false },
    ],
  }

  const edgeDaily = [...edgeDays, ...(edgeToday ? [edgeToday] : [])]
    .reduce<any[]>((rows, row) => {
      const normalized = {
        date: String(row.date),
        devices: finite(row.devices),
        visits: finite(row.visits),
        page_views: finite(row.page_views),
      }
      const found = rows.findIndex((item) => item.date === normalized.date)
      if (found >= 0) rows[found] = normalized
      else rows.push(normalized)
      return rows
    }, [])
    .sort((a, b) => a.date.localeCompare(b.date))

  const miniRows = (value: unknown, fields: string[]) => rowsByDate<any>(value).map((row) => ({
    date: String(row.date),
    ...Object.fromEntries(fields.map((field) => [field, finite(row[field])])),
  }))
  const minis = {
    appActive: miniRows(app.active?.days, ['users']),
    amplitude: miniRows(amplitude.active?.days, ['users']),
    analysis: miniRows(core.app_analysis_daily, ['start', 'complete', 'failed']),
    awsDaily: miniRows(awsCost.daily, ['amount']),
    summary: {
      appActive: {
        d7: finite(app.active?.d7),
        d28: finite(app.active?.d28),
        platforms: platformSummary,
      },
      amplitude: { today: finite(amplitude.active?.today) },
      analysis: {
        failed: sumKnown(rowsByDate<any>(core.app_analysis_daily).slice(-7).map((row) => finite(row.failed))),
      },
      aws: {
        month_to_date: finite(awsCost.month_to_date),
        forecast: finite(awsCost.forecast_month_end) ?? finite(awsCost.forecast),
      },
    },
  }

  const dateProgress = (() => {
    if (!sprintGoal) return null
    const start = Date.parse(`${sprintGoal.start}T00:00:00Z`)
    const end = Date.parse(`${sprintGoal.end}T00:00:00Z`)
    const basis = Date.parse(`${sprintGoal.basis_date}T00:00:00Z`)
    if (![start, end, basis].every(Number.isFinite) || end < start) return null
    return (basis - start + 86_400_000) / (end - start + 86_400_000)
  })()
  const goals = sprintGoal ? { ...sprintGoal, date_progress: dateProgress } : null

  const hostsByName = new Map<string, { host: string; new: number; returning: number; other: number }>()
  for (const row of Array.isArray(funnel.new_returning) ? funnel.new_returning : []) {
    if (!row || typeof row !== 'object') continue
    const host = String(row.host ?? '')
    if (!host) continue
    const value = finite(row.seven_days_users) ?? finite(row.seven_days_sessions)
    if (value === null) continue
    const entry = hostsByName.get(host) ?? { host, new: 0, returning: 0, other: 0 }
    const kind = String(row.kind ?? '').toLowerCase()
    if (kind.startsWith('new')) entry.new += value
    else if (kind.startsWith('return')) entry.returning += value
    else entry.other += value
    hostsByName.set(host, entry)
  }
  const hosts = [...hostsByName.values()].sort(
    (a, b) => b.new + b.returning + b.other - (a.new + a.returning + a.other)
  )

  const status: Array<{ level: 'bad' | 'warn' | 'good'; text: string }> = []
  const metaStatus = ads.account?.status ?? ads.account_status ?? ads.status
  if (metaStatus === 3) status.push({ level: 'bad', text: '메타 광고 계정 미결제 정지' })
  const blocked = finite(deploys.ready_state_counts?.BLOCKED) ?? 0
  if (blocked > 0) status.push({ level: 'warn', text: `Vercel BLOCKED ${count(blocked)}` })
  const badServers = serverHosts.filter((host) => host?.ok === false)
  if (badServers.length) {
    status.push({ level: 'bad', text: `운영 서버 이상 ${count(badServers.length)}대` })
  } else if (serverHosts.length && serverHosts.every((host) => host?.ok === true)) {
    const latency = finite(serverHosts[0]?.latency_ms)
    status.push({ level: 'good', text: `운영 서버 200 · ${latency === null ? '—' : count(latency)}ms` })
  }
  const sectionEntries = Object.entries(sections)
  const goodSections = sectionEntries.filter(([, section]) => section?.ok === true).length
  status.push({
    level: goodSections === sectionEntries.length ? 'good' : 'warn',
    text: `수집 ${goodSections}/${sectionEntries.length}`,
  })
  const monthCost = finite(awsCost.month_to_date)
  const forecastCost = finite(awsCost.forecast_month_end) ?? finite(awsCost.forecast)
  if (monthCost !== null || forecastCost !== null) {
    status.push({
      level: 'good',
      text: `AWS 이달 ${monthCost === null ? '—' : `$${Math.round(monthCost)}`} (예상 ${forecastCost === null ? '—' : `$${Math.round(forecastCost)}`})`,
    })
  }
  for (const token of Array.isArray(tokens.items) ? tokens.items : []) {
    if (token?.urgent) status.push({ level: 'warn', text: `${String(token.name ?? '토큰')} ${count(finite(token.days_remaining))}일 남음` })
  }

  const overview = {
    kpis,
    hero,
    funnels: {
      app: { all: platformAll.app, d7: platformD7.app },
      web: { all: platformAll.web, d7: platformD7.web },
    },
    edgeDaily,
    minis,
    goals,
    hosts,
    status,
  }

  return {
    sections,
    core,
    sprintGoal,
    servers,
    edge,
    review,
    aiUsage,
    deploys,
    traffic,
    funnel,
    jira,
    tokens,
    awsCost,
    ads,
    adsAccountCtrRatio,
    adsAverages,
    projectLabel,
    dailyRows,
    dayKeys,
    firstLiveDay,
    chartDays,
    seriesByProject,
    trendSeries,
    trendMax,
    TREND,
    plotW,
    plotH,
    stepX,
    trendTicks,
    trendDayTicks,
    weekBars,
    weekMax,
    channelBars,
    channelMax,
    yesterdayClicks,
    coreMetrics,
    coreSignup,
    coreSession,
    dailyActive,
    todayClicks,
    todayEvents,
    lastHour,
    nowBasis,
    adsToday,
    nowCollectedAt,
    coreFunnels,
    stepUsers,
    funnelStep,
    usedPeople,
    signedUpPeople,
    hasTeamFilter,
    signupsYesterday,
    activeYesterday,
    teamExcluded,
    reviewCounts,
    serverHosts,
    serverBad,
    gapAll,
    META_HOSTS,
    metaByProject,
    metaRows,
    metaTotal,
    trafficTotal7d,
    inflowRoutes,
    inflowTotals,
    inflowTop,
    edgeYesterday,
    coreGa4,
    subprojectFunnelRows,
    subprojectVisitsError,
    paidCampaignRows,
    paidContentRows,
    adReachRows,
    adReachHasContent,
    adNameById,
    campaignNameById,
    labelCampaign,
    labelContent,
    paidByHost,
    dailySessions,
    newReturning,
    seoulNow,
    seoulDay,
    seoulMinutes,
    activeSprints,
    gapStated,
    urgentToken,
    ops,
    opCount,
    failedOps,
    recentFailedOps,
    runningOps,
    productHint,
    reachHint,
    aiRows,
    aiUnpriced,
    aiCost24,
    aiCost7d,
    aiHint,
    jiraHint,
    overview,
    sectionData,
    trendX,
    trendY,
    trendPath,
    funnelTop,
    isPaidMedium,
    nextOccurrence,
    daysLeft,
    joinHint,
    aiTotal,
  }
}

export function buildAlarms(
  domains: Probe[],
  consents: ConsentProbe,
  snapshotStale: string | null,
  derived: ReturnType<typeof derive>,
) {
  const { sections, serverHosts, urgentToken, recentFailedOps } = derived
  const deadDomains = domains.filter((item) => item.status !== 200)
  // 수집기가 내보내야 할 구역. 통째로 빠지면 Object.entries 에 없어서
  // "미연결"로도 안 잡히므로, 목록과 대조해 빠진 것도 이상으로 센다.

  const brokenSections = EXPECTED_SECTIONS.filter((name) => !sections[name]?.ok)

  const alarms: string[] = [
    ...(deadDomains.length ? [`응답 이상 ${deadDomains.length}곳`] : []),
    ...serverHosts.flatMap((host: any) =>
      serverAlarms(host).map((alarm) => `${host.name} 서버 ${alarm}`)
    ),
    ...(urgentToken?.urgent ? [`${urgentToken.name} ${urgentToken.days_remaining}일 남음`] : []),
    ...recentFailedOps.map((row: any) => `AI ${row.kind} 실패 ${row.h24}건 (최근 24시간)`),
    ...(consents.error ? ['동의 문서 조회 실패'] : []),
    ...(snapshotStale ? ['스냅샷을 저장소에서 못 읽음'] : []),
    ...brokenSections.map((name) => `${name} 미연결`),
  ]
  return alarms
}

export function buildInfraHint(
  domains: Probe[] | null,
  alarms: string[],
  derived: ReturnType<typeof derive>,
) {
  const { serverHosts, serverBad, urgentToken, joinHint } = derived
  const deadDomains = domains?.filter((item) => item.status !== 200) ?? []
  return alarms.length
    ? alarms.slice(0, 2).join(' · ') + (alarms.length > 2 ? ` 외 ${alarms.length - 2}건` : '')
    : joinHint([
        domains ? `도메인 ${domains.length - deadDomains.length}/${domains.length}` : null,
        serverHosts.length ? `서버 ${serverHosts.length - serverBad}/${serverHosts.length}` : null,
        urgentToken ? `토큰 ${urgentToken.days_remaining}일` : null,
      ])
}
