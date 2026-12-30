import { Buffer } from 'node:buffer'
import { env } from './env'

export type LangfuseWindow = {
  traces: number | null
  calls: number
  errors: number
  costUsd: number
  tokens: number
  steps: Array<{ name: string; calls: number; errors: number; costUsd: number; tokens: number; latencyAvgSec: number | null }>
  models: Array<{ model: string; calls: number; costUsd: number; tokens: number }>
  scores: Array<{ name: string; kind: 'numeric' | 'boolean'; avg: number; count: number }>
}
export type LangfuseReport =
  | { ok: false; error: string; host: string | null; projectUrl: string | null }
  | { ok: true; host: string; projectUrl: string | null; asOf: string; h24: LangfuseWindow; d7: LangfuseWindow }

function links() {
  const host = env('LANGFUSE_HOST')?.replace(/\/+$/, '') || null
  const projectId = env('LANGFUSE_PROJECT_ID')
  return { host, projectUrl: host && projectId ? `${host}/project/${projectId}` : null }
}

export function langfuseTraceUrl(practiceSessionId: string): string | null {
  const { projectUrl } = links()
  return projectUrl ? `${projectUrl}/traces/${practiceSessionId.replace(/-/g, '')}` : null
}

const number = (value: unknown): number => Number.isFinite(Number(value)) ? Number(value) : 0
const MISSING_ENV = 'LANGFUSE_HOST · LANGFUSE_PUBLIC_KEY · LANGFUSE_SECRET_KEY 환경변수가 없다'
// AI 탭과 원문 화면이 같이 쓰는 단계 이름. 모르는 단계는 원래 이름을 그대로 보인다.
export const stepLabels: Record<string, string> = { observation: '관찰(영상)', transcription: '받아쓰기', 'coach.turn': '코치 1차', 'coach.regeneration': '코치 재생성', report: '코칭 노트', 'memory.extraction': '기억 추출' }

function authorizationHeader(): string | null {
  const publicKey = env('LANGFUSE_PUBLIC_KEY')
  const secretKey = env('LANGFUSE_SECRET_KEY')
  return publicKey && secretKey ? `Basic ${Buffer.from(`${publicKey}:${secretKey}`).toString('base64')}` : null
}

async function request(fetchImpl: typeof fetch, authorization: string, url: URL, kind: 'metrics' | 'observations') {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 5000)
  let status: number | undefined
  try {
    const response = await fetchImpl(url, { headers: { Authorization: authorization }, signal: controller.signal })
    if (!response.ok) { status = response.status; throw new Error() }
    return await response.json()
  } catch {
    // 외부 예외에는 주소나 인증값이 섞일 수 있어 정해진 문구만 내보낸다.
    throw new Error(controller.signal.aborted ? `시간 초과 (${kind})` : status !== undefined ? `HTTP ${status} (${kind})` : `응답을 읽지 못했다 (${kind})`)
  } finally {
    clearTimeout(timer)
  }
}
type Row = Record<string, unknown>
const usageMetrics = [
  { measure: 'count', aggregation: 'count' },
  { measure: 'totalCost', aggregation: 'sum' },
  { measure: 'totalTokens', aggregation: 'sum' },
]

export async function readLangfuse(opts: { now?: Date; fetchImpl?: typeof fetch } = {}): Promise<LangfuseReport> {
  const { host, projectUrl } = links()
  const authorization = authorizationHeader()
  if (!host || !authorization) {
    return { ok: false, error: MISSING_ENV, host, projectUrl }
  }
  const now = opts.now ?? new Date()
  const fetchImpl = opts.fetchImpl ?? fetch
  const auth: string = authorization
  async function window(days: number): Promise<LangfuseWindow> {
    const fromTimestamp = new Date(now.getTime() - days * 86400000).toISOString()
    const toTimestamp = now.toISOString()
    async function metrics(view: string, dimensions: string[], measures = usageMetrics): Promise<Row[]> {
      const url = new URL(`${host}/api/public/v2/metrics`)
      url.searchParams.set('query', JSON.stringify({ view, metrics: measures, dimensions: dimensions.map(field => ({ field })), filters: [], fromTimestamp, toTimestamp }))
      const result = await request(fetchImpl, auth, url, 'metrics')
      if (!Array.isArray(result?.data) || result.data.some((row: unknown) => !row || typeof row !== 'object')) throw new Error('응답을 읽지 못했다 (metrics)')
      return result.data
    }
    const scoreMetrics = [{ measure: 'value', aggregation: 'avg' }, { measure: 'count', aggregation: 'count' }]
    const [stepRows, modelRows, numeric, boolean, traceRows] = await Promise.all([
      metrics('observations', ['name', 'level'], [...usageMetrics, { measure: 'latency', aggregation: 'avg' }]),
      metrics('observations', ['providedModelName']),
      metrics('scores-numeric', ['name'], scoreMetrics),
      metrics('scores-boolean', ['name'], scoreMetrics),
      // v4 events_only 배포에는 /api/public/traces 가 없어 코칭 세션 기록 수를 traceId 고유 개수로 센다.
      metrics('observations', [], [{ measure: 'traceId', aggregation: 'uniq' }]),
    ])
    const grouped = new Map<string, LangfuseWindow['steps'][number] & { latencySum: number }>()
    for (const row of stepRows) {
      const name = String(row.name ?? '')
      const step = grouped.get(name) ?? { name, calls: 0, errors: 0, costUsd: 0, tokens: 0, latencyAvgSec: null, latencySum: 0 }
      const calls = number(row.count_count)
      step.calls += calls
      step.errors += row.level === 'ERROR' ? calls : 0
      step.costUsd += number(row.sum_totalCost)
      step.tokens += number(row.sum_totalTokens)
      step.latencySum += number(row.avg_latency) / 1000 * calls // metrics 의 latency 는 밀리초다
      grouped.set(name, step)
    }
    const steps = [...grouped.values()].map(({ latencySum, ...step }) => ({ ...step, latencyAvgSec: step.calls ? latencySum / step.calls : null })).sort((a, b) => a.name.localeCompare(b.name))
    return {
      traces: traceRows[0]?.uniq_traceId == null ? null : number(traceRows[0].uniq_traceId),
      ...steps.reduce((sum, step) => ({ calls: sum.calls + step.calls, errors: sum.errors + step.errors, costUsd: sum.costUsd + step.costUsd, tokens: sum.tokens + step.tokens }), { calls: 0, errors: 0, costUsd: 0, tokens: 0 }),
      steps,
      models: modelRows.map(row => ({ model: String(row.providedModelName || '(모델 없음)'), calls: number(row.count_count), costUsd: number(row.sum_totalCost), tokens: number(row.sum_totalTokens) })).sort((a, b) => a.model.localeCompare(b.model)),
      // 자료형은 이름이 아니라 어느 view 에서 왔는지로 정한다 — 이름은 바뀐 적이 있다(report.blocked → coach.report_blocked).
      scores: [...numeric.map(row => ({ row, kind: 'numeric' as const })), ...boolean.map(row => ({ row, kind: 'boolean' as const }))]
        .map(({ row, kind }) => ({ name: String(row.name ?? ''), kind, avg: number(row.avg_value), count: number(row.count_count) }))
        .sort((a, b) => a.name.localeCompare(b.name)),
    }
  }
  try {
    const [h24, d7] = await Promise.all([window(1), window(7)])
    return { ok: true, host, projectUrl, asOf: now.toISOString(), h24, d7 }
  } catch (error) {
    const message = error instanceof Error && /^(HTTP \d+|시간 초과|응답을 읽지 못했다) \(metrics\)$/.test(error.message) ? error.message : '응답을 읽지 못했다 (metrics)'
    return { ok: false, error: message, host, projectUrl }
  }
}

export type LangfuseObservation = {
  id: string
  name: string
  type: string
  level: string
  statusMessage: string
  startTime: string
  latencySec: number | null
  model: string
  costUsd: number
  input: string
  output: string
}
export type LangfuseObservationsResult =
  | { ok: false; error: string; traceUrl: string | null }
  | { ok: true; traceUrl: string | null; observations: LangfuseObservation[] }

// 모델 응답은 JSON 을 한 줄 문자열로 담아 오는 일이 많아, JSON 으로 읽히면 들여써서 보인다.
function text(value: unknown): string {
  if (value == null) return ''
  if (typeof value !== 'string') return JSON.stringify(value, null, 2)
  if (!/^\s*[[{]/.test(value)) return value
  try { return JSON.stringify(JSON.parse(value), null, 2) } catch { return value }
}

// 한 코칭 세션의 LLM 호출 원문. v4 events_only 배포라 v2 observations 만 쓸 수 있다.
export async function readLangfuseObservations(practiceSessionId: string, opts: { fetchImpl?: typeof fetch } = {}): Promise<LangfuseObservationsResult> {
  const { host } = links()
  const traceUrl = langfuseTraceUrl(practiceSessionId)
  const authorization = authorizationHeader()
  if (!host || !authorization) return { ok: false, error: MISSING_ENV, traceUrl }
  const fetchImpl = opts.fetchImpl ?? fetch
  const rows: Row[] = []
  let cursor = ''
  try {
    // 한 세션이 수백 건을 넘을 일은 없지만, 커서가 끝나지 않는 경우를 막으려 5쪽에서 멈춘다.
    for (let page = 0; page < 5; page++) {
      const url = new URL(`${host}/api/public/v2/observations`)
      url.search = new URLSearchParams({ traceId: practiceSessionId.replace(/-/g, ''), fields: 'core,basic,io,model,usage', limit: '100', ...(cursor ? { cursor } : {}) }).toString()
      const result = await request(fetchImpl, authorization, url, 'observations')
      if (!Array.isArray(result?.data)) throw new Error('응답을 읽지 못했다 (observations)')
      rows.push(...result.data.filter((row: unknown) => row && typeof row === 'object'))
      cursor = typeof result.meta?.cursor === 'string' ? result.meta.cursor : ''
      if (!cursor || result.data.length === 0) break
    }
  } catch (error) {
    const message = error instanceof Error && /^(HTTP \d+|시간 초과|응답을 읽지 못했다) \(observations\)$/.test(error.message) ? error.message : '응답을 읽지 못했다 (observations)'
    return { ok: false, error: message, traceUrl }
  }
  const observations = rows.map(row => ({
    id: String(row.id ?? ''),
    name: String(row.name ?? ''),
    type: String(row.type ?? ''),
    level: String(row.level ?? ''),
    statusMessage: String(row.statusMessage ?? ''),
    startTime: String(row.startTime ?? ''),
    // v2 observations 의 latency 는 초다(metrics 의 latency 는 밀리초).
    latencySec: row.latency == null ? null : number(row.latency),
    model: String(row.model ?? ''),
    costUsd: number(row.totalCost),
    input: text(row.input),
    output: text(row.output),
  })).sort((a, b) => a.startTime.localeCompare(b.startTime))
  return { ok: true, traceUrl, observations }
}
