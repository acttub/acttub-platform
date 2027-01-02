/** Langfuse 공개 API 에서 LLM 호출 기록을 요청 시점에 읽는다. v4 events_only 배포라 v2 주소만 쓸 수 있다. */
import { Buffer } from 'node:buffer'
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
  if (!host || !publicKey || !secretKey) return { ok: false as const, error: '서버 열쇠가 설정되지 않음' }
  const headers = { Authorization: `Basic ${Buffer.from(`${publicKey}:${secretKey}`).toString('base64')}` }
  async function get(query: Record<string, string>): Promise<Row> {
    const signal = AbortSignal.timeout(5000)
    try {
      const response = await fetchImpl(`${host}/api/public/v2/${kind}?${new URLSearchParams(query)}`, { headers, signal })
      if (!response.ok) throw new Failure(String(response.status))
      const reply = await response.json()
      if (!Array.isArray(reply?.data) || reply.data.some((row: unknown) => !row || typeof row !== 'object')) throw new Error()
      return reply
    } catch (error) {
      throw signal.aborted ? new Failure('5초 안에 답하지 않음') : error
    }
  }
  try {
    return { ok: true as const, ...await run(get) }
  } catch (error) {
    return { ok: false as const, error: error instanceof Failure ? error.message : '답을 읽지 못함' }
  }
}

export const number = (value: unknown): number => (Number.isFinite(Number(value)) ? Number(value) : 0)
export const total = (rows: Row[], column: string) => sum(rows.map((row) => number(row[column])))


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
