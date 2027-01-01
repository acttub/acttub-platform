import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { langfuseTraceUrl, readLangfuseObservations } from './langfuse'

describe('Langfuse 호출 원문', () => {
  const id = '00112233-4455-6677-8899-aabbccddeeff'
  beforeEach(() => {
    vi.stubEnv('LANGFUSE_HOST', 'https://example.test/')
    vi.stubEnv('LANGFUSE_PUBLIC_KEY', 'pk')
    vi.stubEnv('LANGFUSE_SECRET_KEY', 'sk')
    vi.stubEnv('LANGFUSE_PROJECT_ID', 'p1')
  })
  afterEach(() => { vi.unstubAllEnvs(); vi.restoreAllMocks() })
  it('trace 링크는 하이픈을 없애고 host·project 가 없으면 생략한다', () => {
    expect(langfuseTraceUrl(id)).toBe('https://example.test/project/p1/traces/00112233445566778899aabbccddeeff')
    for (const missing of ['LANGFUSE_PROJECT_ID', 'LANGFUSE_HOST']) {
      vi.stubEnv(missing, '')
      expect(langfuseTraceUrl(id)).toBe(null)
      vi.stubEnv(missing, 'p1')
    }
  })
  it.each(['LANGFUSE_HOST', 'LANGFUSE_PUBLIC_KEY', 'LANGFUSE_SECRET_KEY'])('%s 없으면 요청하지 않는다', async (missing) => {
    vi.stubEnv(missing, '')
    const fetchImpl = vi.fn()
    expect(await readLangfuseObservations(id, { fetchImpl })).toMatchObject({ ok: false, error: '서버 열쇠가 설정되지 않음' })
    expect(fetchImpl).not.toHaveBeenCalled()
  })
  it('5초 뒤 멈추고 바깥 오류의 글은 옮기지 않는다', async () => {
    const clock = new AbortController()
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(clock.signal)
    const pending = readLangfuseObservations(id, { fetchImpl: (_input, init) => new Promise((_resolve, reject) => init?.signal?.addEventListener('abort', () => reject(new Error('비밀 주소')))) })
    clock.abort()
    expect(await pending).toMatchObject({ ok: false, error: '5초 안에 답하지 않음' })
    expect(timeout).toHaveBeenCalledWith(5000)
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
    expect(result).toEqual({ ok: false, error: '401', traceUrl: 'https://example.test/project/p1/traces/00112233445566778899aabbccddeeff' })
  })
  it('JSON 문자열은 들여쓰고 JSON 이 아닌 문자열은 그대로 둔다', async () => {
    const fetchImpl: typeof fetch = async () => Response.json({ data: [{ id: 'j', startTime: '1', input: '{"a":[1]}', output: '{ 깨진 json' }] })
    const result = await readLangfuseObservations(id, { fetchImpl })
    expect(result.ok && [result.observations[0].input, result.observations[0].output]).toEqual(['{\n  "a": [\n    1\n  ]\n}', '{ 깨진 json'])
  })
  it('data 가 배열이 아니면 읽지 못한 것으로 본다', async () => {
    expect(await readLangfuseObservations(id, { fetchImpl: async () => Response.json({}) })).toMatchObject({ ok: false, error: '답을 읽지 못함' })
  })
})
