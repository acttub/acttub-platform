import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { langfuseTraceUrl, readLangfuse, readLangfuseObservations } from './langfuse'

const now = new Date('2026-09-13T00:00:00.000Z')
const sample = (url: URL) => {
  const query = JSON.parse(url.searchParams.get('query')!)
  if (query.metrics[0].measure === 'traceId') return { data: [{ uniq_traceId: '4' }] }
  if (query.view === 'scores-numeric') return { data: [{ name: 'observation.count', avg_value: '3.5', count_count: '4' }] }
  if (query.view === 'scores-boolean') return { data: [{ name: 'coach.report_blocked', avg_value: '0', count_count: '4' }, { name: 'coach.regenerated', avg_value: '0.25', count_count: '4' }] }
  if (query.dimensions[0].field === 'providedModelName') return { data: [{ providedModelName: 'gemini', count_count: '3', sum_totalCost: '0.3', sum_totalTokens: '30' }, { providedModelName: '', count_count: '1', sum_totalCost: '0.2', sum_totalTokens: '20' }] }
  return { data: [{ name: 'coach.turn', level: 'DEFAULT', count_count: '3', sum_totalCost: '0.3', sum_totalTokens: '30', avg_latency: '2000' }, { name: 'coach.turn', level: 'ERROR', count_count: '1', sum_totalCost: '0.2', sum_totalTokens: '20', avg_latency: '6000' }, { name: 'report', count_count: 'bad', sum_totalCost: null }] }
}

describe('Langfuse 공개 API', () => {
  beforeEach(() => {
    vi.stubEnv('LANGFUSE_HOST', 'https://example.test/')
    vi.stubEnv('LANGFUSE_PUBLIC_KEY', 'pk')
    vi.stubEnv('LANGFUSE_SECRET_KEY', 'sk')
    vi.stubEnv('LANGFUSE_PROJECT_ID', 'p1')
  })
  afterEach(() => { vi.unstubAllEnvs(); vi.restoreAllMocks() })
  it.each(['LANGFUSE_HOST', 'LANGFUSE_PUBLIC_KEY', 'LANGFUSE_SECRET_KEY'])('%s 없으면 요청하지 않는다', async key => {
    vi.stubEnv(key, '')
    const fetchImpl = vi.fn()
    expect(await readLangfuse({ fetchImpl })).toMatchObject({ ok: false, error: 'LANGFUSE_HOST · LANGFUSE_PUBLIC_KEY · LANGFUSE_SECRET_KEY 환경변수가 없다' })
    expect(fetchImpl).not.toHaveBeenCalled()
  })
  it('두 창의 쿼리·인증·가중 평균과 합계를 검증한다', async () => {
    const fetchImpl = vi.fn<typeof fetch>(async input => Response.json(sample(new URL(String(input)))))
    const result = await readLangfuse({ now, fetchImpl })
    expect(result.ok).toBe(true)
    if (!result.ok) return
    expect(result.asOf).toBe(now.toISOString())
    expect(result.projectUrl).toBe('https://example.test/project/p1')
    expect(result.h24).toEqual({ traces: 4, calls: 4, errors: 1, costUsd: 0.5, tokens: 50,
      steps: [{ name: 'coach.turn', calls: 4, errors: 1, costUsd: 0.5, tokens: 50, latencyAvgSec: 3 }, { name: 'report', calls: 0, errors: 0, costUsd: 0, tokens: 0, latencyAvgSec: null }],
      models: [{ model: '(모델 없음)', calls: 1, costUsd: 0.2, tokens: 20 }, { model: 'gemini', calls: 3, costUsd: 0.3, tokens: 30 }],
      scores: [{ name: 'coach.regenerated', kind: 'boolean', avg: 0.25, count: 4 }, { name: 'coach.report_blocked', kind: 'boolean', avg: 0, count: 4 }, { name: 'observation.count', kind: 'numeric', avg: 3.5, count: 4 }],
    })
    expect(result.d7).toEqual(result.h24)
    expect(fetchImpl).toHaveBeenCalledTimes(10)
    for (const [i, [input, init]] of fetchImpl.mock.calls.entries()) {
      expect(new Headers(init?.headers).get('Authorization')).toBe(`Basic ${Buffer.from('pk:sk').toString('base64')}`)
      const url = new URL(String(input))
      const query = JSON.parse(url.searchParams.get('query')!)
      expect(query.fromTimestamp).toBe(i < 5 ? '2026-09-12T00:00:00.000Z' : '2026-09-06T00:00:00.000Z')
      expect(query.toTimestamp).toBe(now.toISOString())
      expect(url.pathname).toBe('/api/public/v2/metrics')
      expect(query.filters).toEqual([])
      if (i % 5 < 4) {
        expect(query.dimensions).toEqual(i % 5 === 0 ? [{ field: 'name' }, { field: 'level' }] : [{ field: i % 5 === 1 ? 'providedModelName' : 'name' }])
        expect(query.metrics).toEqual(i % 5 >= 2 ? [{ measure: 'value', aggregation: 'avg' }, { measure: 'count', aggregation: 'count' }] : [{ measure: 'count', aggregation: 'count' }, { measure: 'totalCost', aggregation: 'sum' }, { measure: 'totalTokens', aggregation: 'sum' }, ...(i % 5 === 0 ? [{ measure: 'latency', aggregation: 'avg' }] : [])])
      } else {
        expect(query).toMatchObject({ view: 'observations', dimensions: [], metrics: [{ measure: 'traceId', aggregation: 'uniq' }] })
      }
    }
  })
  const isTraceCount = (input: RequestInfo | URL) => JSON.parse(new URL(String(input)).searchParams.get('query')!).metrics[0].measure === 'traceId'
  it('metrics HTTP 실패는 전체 미연결이다', async () => {
    const fetchImpl: typeof fetch = async input => isTraceCount(input) ? new Response('비밀 본문', { status: 401 }) : Response.json(sample(new URL(String(input))))
    expect(await readLangfuse({ now, fetchImpl })).toMatchObject({ ok: false, error: 'HTTP 401 (metrics)' })
  })
  it('traceId 고유 개수 행이 없으면 null 이다', async () => {
    const result = await readLangfuse({ now, fetchImpl: async input => Response.json(isTraceCount(input) ? { data: [] } : sample(new URL(String(input)))) })
    expect(result.ok && result.h24.traces).toBe(null)
  })
  it('5초 뒤 중단하고 요청 종류만 표시한다', async () => {
    const clock = new AbortController()
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(clock.signal)
    const pending = readLangfuse({ now, fetchImpl: async (input, init) => {
      if (!isTraceCount(input)) return Response.json(sample(new URL(String(input))))
      return new Promise((_resolve, reject) => init?.signal?.addEventListener('abort', () => reject(new Error('비밀 주소'))))
    } })
    clock.abort()
    expect(await pending).toMatchObject({ ok: false, error: '시간 초과 (metrics)' })
    expect(timeout).toHaveBeenCalledWith(5000)
  })
  it('trace 링크는 하이픈을 없애고 host·project 가 없으면 생략한다', () => {
    expect(langfuseTraceUrl('00112233-4455-6677-8899-aabbccddeeff')).toBe('https://example.test/project/p1/traces/00112233445566778899aabbccddeeff')
    vi.stubEnv('LANGFUSE_PROJECT_ID', '')
    expect(langfuseTraceUrl('id')).toBe(null)
    vi.stubEnv('LANGFUSE_PROJECT_ID', 'p1')
    vi.stubEnv('LANGFUSE_HOST', '')
    expect(langfuseTraceUrl('id')).toBe(null)
  })
})

describe('Langfuse 호출 원문', () => {
  const id = '00112233-4455-6677-8899-aabbccddeeff'
  beforeEach(() => {
    vi.stubEnv('LANGFUSE_HOST', 'https://example.test/')
    vi.stubEnv('LANGFUSE_PUBLIC_KEY', 'pk')
    vi.stubEnv('LANGFUSE_SECRET_KEY', 'sk')
    vi.stubEnv('LANGFUSE_PROJECT_ID', 'p1')
  })
  afterEach(() => { vi.unstubAllEnvs(); vi.restoreAllMocks() })
  it('환경변수가 없으면 요청하지 않는다', async () => {
    vi.stubEnv('LANGFUSE_SECRET_KEY', '')
    const fetchImpl = vi.fn()
    expect(await readLangfuseObservations(id, { fetchImpl })).toMatchObject({ ok: false, error: 'LANGFUSE_HOST · LANGFUSE_PUBLIC_KEY · LANGFUSE_SECRET_KEY 환경변수가 없다' })
    expect(fetchImpl).not.toHaveBeenCalled()
  })
  it('하이픈 없는 traceId 로 커서를 따라 읽고 시각순으로 문자열화한다', async () => {
    const pages = [
      { data: [{ id: 'b', name: 'coach.turn', startTime: '2026-09-17T09:02:00Z', latency: '6.5', model: 'gpt', totalCost: '0.01', input: { messages: ['안녕'] }, output: '답' }], meta: { cursor: 'c1' } },
      { data: [{ id: 'a', name: 'observation', level: 'ERROR', statusMessage: '실패', startTime: '2026-09-17T09:01:00Z', latency: null, input: '프롬프트', output: null }], meta: {} },
    ]
    const fetchImpl = vi.fn<typeof fetch>(async () => Response.json(pages.shift()))
    const result = await readLangfuseObservations(id, { fetchImpl })
    expect(fetchImpl).toHaveBeenCalledTimes(2)
    const [first, second] = fetchImpl.mock.calls.map(([input, init]) => ({ url: new URL(String(input)), auth: new Headers(init?.headers).get('Authorization') }))
    expect(first.url.pathname).toBe('/api/public/v2/observations')
    expect(Object.fromEntries(first.url.searchParams)).toEqual({ traceId: '00112233445566778899aabbccddeeff', fields: 'core,basic,io,model,usage', limit: '100' })
    expect(second.url.searchParams.get('cursor')).toBe('c1')
    expect(first.auth).toBe(`Basic ${Buffer.from('pk:sk').toString('base64')}`)
    expect(result).toEqual({ ok: true, traceUrl: 'https://example.test/project/p1/traces/00112233445566778899aabbccddeeff', observations: [
      { id: 'a', name: 'observation', type: '', level: 'ERROR', statusMessage: '실패', startTime: '2026-09-17T09:01:00Z', latencySec: null, model: '', costUsd: 0, input: '프롬프트', output: '' },
      { id: 'b', name: 'coach.turn', type: '', level: '', statusMessage: '', startTime: '2026-09-17T09:02:00Z', latencySec: 6.5, model: 'gpt', costUsd: 0.01, input: JSON.stringify({ messages: ['안녕'] }, null, 2), output: '답' },
    ] })
  })
  it('커서가 끝나지 않아도 5쪽에서 멈춘다', async () => {
    const fetchImpl = vi.fn<typeof fetch>(async () => Response.json({ data: [{ id: 'x', startTime: '' }], meta: { cursor: 'again' } }))
    const result = await readLangfuseObservations(id, { fetchImpl })
    expect(fetchImpl).toHaveBeenCalledTimes(5)
    expect(result.ok && result.observations.length).toBe(5)
  })
  it('HTTP 실패는 본문 없이 정해진 문구만 낸다', async () => {
    const result = await readLangfuseObservations(id, { fetchImpl: async () => new Response('비밀 본문', { status: 401 }) })
    expect(result).toEqual({ ok: false, error: 'HTTP 401 (observations)', traceUrl: 'https://example.test/project/p1/traces/00112233445566778899aabbccddeeff' })
  })
  it('JSON 문자열은 들여쓰고 JSON 이 아닌 문자열은 그대로 둔다', async () => {
    const fetchImpl: typeof fetch = async () => Response.json({ data: [{ id: 'j', startTime: '1', input: '{"a":[1]}', output: '{ 깨진 json' }] })
    const result = await readLangfuseObservations(id, { fetchImpl })
    expect(result.ok && [result.observations[0].input, result.observations[0].output]).toEqual(['{\n  "a": [\n    1\n  ]\n}', '{ 깨진 json'])
  })
  it('data 가 배열이 아니면 읽지 못한 것으로 본다', async () => {
    expect(await readLangfuseObservations(id, { fetchImpl: async () => Response.json({}) })).toMatchObject({ ok: false, error: '응답을 읽지 못했다 (observations)' })
  })
})
