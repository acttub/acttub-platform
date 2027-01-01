/** Langfuse 공개 API 에서 LLM 호출 기록을 요청 시점에 읽는다. v4 events_only 배포라 v2 주소만 쓸 수 있다. */
import { Buffer } from 'node:buffer'
import { DAY } from './days'
import { env } from './env'
import { by, sum, text, type Row } from './rows'

/** AI 비용과 원문 화면이 같이 쓰는 단계 이름. 파이프라인 순서이고, 모르는 단계는 원래 이름을 그대로 보인다. */
export const stepLabels: Record<string, string> = {
  observation: '영상에서 본 것 적기', transcription: '말 받아 적기', 'coach.turn': '코치의 말 쓰기', 'coach.regeneration': '코치의 말 다시 쓰기', report: '연습 노트 쓰기', 'memory.extraction': '기억할 것 고르기',
}

function links() {
  const host = env('LANGFUSE_HOST')?.replace(/\/+$/, '') || null
  const projectId = env('LANGFUSE_PROJECT_ID')
  return { host, projectUrl: host && projectId ? `${host}/project/${projectId}` : null }
}
const traceId = (practiceSessionId: string) => practiceSessionId.replaceAll('-', '')
export function langfuseTraceUrl(practiceSessionId: string): string | null {
  const { projectUrl } = links()
  return projectUrl && `${projectUrl}/traces/${traceId(practiceSessionId)}`
}

/** 까닭을 정해진 문구로 적은 실패. */
class Failure extends Error {}

/** 연결 값이 없거나 읽지 못하면 까닭만 돌려준다. 외부 예외에는 주소나 인증값이 섞일 수 있어 정해진 문구만 내보낸다. */
export async function langfuse<T>(kind: 'metrics' | 'observations', fetchImpl: typeof fetch, run: (get: (query: Record<string, string>) => Promise<Row>) => Promise<T>) {
  const { host } = links()
  const [publicKey, secretKey] = [env('LANGFUSE_PUBLIC_KEY'), env('LANGFUSE_SECRET_KEY')]
  if (!host || !publicKey || !secretKey) return { ok: false as const, error: 'LANGFUSE_HOST · LANGFUSE_PUBLIC_KEY · LANGFUSE_SECRET_KEY 환경변수가 없다' }
  const headers = { Authorization: `Basic ${Buffer.from(`${publicKey}:${secretKey}`).toString('base64')}` }
  async function get(query: Record<string, string>): Promise<Row> {
    const signal = AbortSignal.timeout(5000)
    try {
      const response = await fetchImpl(`${host}/api/public/v2/${kind}?${new URLSearchParams(query)}`, { headers, signal })
      if (!response.ok) throw new Failure(`HTTP ${response.status}`)
      const reply = await response.json()
      if (!Array.isArray(reply?.data) || reply.data.some((row: unknown) => !row || typeof row !== 'object')) throw new Error()
      return reply
    } catch (error) {
      throw signal.aborted ? new Failure('시간 초과') : error
    }
  }
  try {
    return { ok: true as const, ...await run(get) }
  } catch (error) {
    return { ok: false as const, error: `${error instanceof Failure ? error.message : '응답을 읽지 못했다'} (${kind})` }
  }
}

export const number = (value: unknown): number => (Number.isFinite(Number(value)) ? Number(value) : 0)
export const total = (rows: Row[], column: string) => sum(rows.map((row) => number(row[column])))
/** 물을 때 적는 「집계_값」이 답에 오는 칸 이름이다. */
const USAGE = ['count_count', 'sum_totalCost', 'sum_totalTokens']
const usage = (rows: Row[]) => ({ calls: total(rows, 'count_count'), costUsd: total(rows, 'sum_totalCost'), tokens: total(rows, 'sum_totalTokens') })
const errors = (rows: Row[]) => total(rows.filter((row) => row.level === 'ERROR'), 'count_count')

/** 최근 24시간과 7일의 호출을 단계·모델·점수별로 더한 것. */
export async function readLangfuse({ now = new Date(), fetchImpl = fetch }: { now?: Date; fetchImpl?: typeof fetch } = {}) {
  const toTimestamp = now.toISOString()
  const result = await langfuse('metrics', fetchImpl, async (get) => {
    async function window(days: number) {
      const fromTimestamp = new Date(now.getTime() - days * DAY).toISOString()
      async function metrics(view: string, fields: string[], columns: string[]): Promise<Row[]> {
        const measures = columns.map((column) => column.split('_')).map(([aggregation, measure]) => ({ measure, aggregation }))
        const query = { view, metrics: measures, dimensions: fields.map((field) => ({ field })), filters: [], fromTimestamp, toTimestamp }
        return (await get({ query: JSON.stringify(query) })).data
      }
      const [steps, models, numeric, boolean, [traces]] = await Promise.all([
        metrics('observations', ['name', 'level'], [...USAGE, 'avg_latency']),
        metrics('observations', ['providedModelName'], USAGE),
        metrics('scores-numeric', ['name'], ['avg_value', 'count_count']),
        metrics('scores-boolean', ['name'], ['avg_value', 'count_count']),
        // 이 배포에는 /api/public/traces 가 없어 코칭 세션 기록 수를 traceId 고유 개수로 센다.
        metrics('observations', [], ['uniq_traceId']),
      ])
      return {
        traces: traces?.uniq_traceId == null ? null : number(traces.uniq_traceId),
        ...usage(steps),
        errors: errors(steps),
        steps: [...Map.groupBy(steps, (row) => String(row.name ?? ''))].map(([name, rows]) => {
          const { calls, ...rest } = usage(rows)
          // metrics 의 latency 는 밀리초다. 호출 수만큼 무게를 두어 평균을 낸다.
          const milliseconds = sum(rows.map((row) => number(row.avg_latency) * number(row.count_count)))
          return { name, calls, ...rest, errors: errors(rows), latencyAvgSec: calls ? milliseconds / calls / 1000 : null }
        }).sort(by((row) => row.name)),
        models: models.map((row) => ({ model: String(row.providedModelName || '(모델 없음)'), ...usage([row]) })).sort(by((row) => row.model)),
        // 자료형은 이름이 아니라 어느 view 에서 왔는지로 정한다 — 이름은 바뀐 적이 있다(report.blocked → coach.report_blocked).
        scores: Object.entries({ numeric, boolean })
          .flatMap(([kind, rows]) => rows.map((row) => ({ name: String(row.name ?? ''), kind, avg: number(row.avg_value), count: number(row.count_count) })))
          .sort(by((row) => row.name)),
      }
    }
    const [h24, d7] = await Promise.all([window(1), window(7)])
    return { asOf: toTimestamp, h24, d7 }
  })
  return { projectUrl: links().projectUrl, ...result }
}

/** 모델 응답은 JSON 을 한 줄 문자열로 담아 오는 일이 많아, JSON 으로 읽히면 들여써서 보인다. */
function readable(value: unknown): string {
  if (value == null) return ''
  if (typeof value !== 'string') return JSON.stringify(value, null, 2)
  try { return /^\s*[[{]/.test(value) ? JSON.stringify(JSON.parse(value), null, 2) : value } catch { return value }
}

/** 한 코칭 세션의 LLM 호출 원문을 시각순으로. */
export async function readLangfuseObservations(practiceSessionId: string, { fetchImpl = fetch }: { fetchImpl?: typeof fetch } = {}) {
  const result = await langfuse('observations', fetchImpl, async (get) => {
    const rows: Row[] = []
    let cursor: string | null = null
    // 한 세션이 수백 건을 넘을 일은 없지만, 커서가 끝나지 않는 경우를 막으려 5쪽에서 멈춘다.
    for (let page = 0; page < 5; page++) {
      const { data, meta } = await get({ traceId: traceId(practiceSessionId), fields: 'core,basic,io,model,usage', limit: '100', ...(cursor && { cursor }) })
      rows.push(...data)
      cursor = text(meta?.cursor)
      if (!cursor || !data.length) break
    }
    const observations = rows.map((row) => {
      const [id, name, type, level, statusMessage, startTime, model] = [row.id, row.name, row.type, row.level, row.statusMessage, row.startTime, row.model].map((value) => String(value ?? ''))
      return {
        id, name, type, level, statusMessage, startTime, model,
        latencySec: row.latency == null ? null : number(row.latency), // 여기의 latency 는 초다(metrics 는 밀리초).
        costUsd: number(row.totalCost),
        input: readable(row.input),
        output: readable(row.output),
      }
    })
    return { observations: observations.sort(by((row) => row.startTime)) }
  })
  return { traceUrl: langfuseTraceUrl(practiceSessionId), ...result }
}
