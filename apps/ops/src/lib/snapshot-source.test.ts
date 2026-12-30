import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { gzipSync } from 'node:zlib'

beforeEach(() => {
  vi.resetModules() // 직전에 읽은 저장본이 모듈에 남아 있다
  vi.useFakeTimers({ toFake: ['Date'], now: 0 })
  vi.stubEnv('GITHUB_TOKEN', 'test-token')
})
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const answers = (reply: (url: string, init: RequestInit & { headers: Record<string, string> }) => Response | Promise<Response>) => {
  const api = vi.fn(async (url: string, init: any) => reply(url, init))
  vi.stubGlobal('fetch', api)
  return api
}

function fakeGitHub() {
  const now = { snapshot: { generated_at: 'a', sections: {} }, etag: '"v1"' }
  const api = answers((_url, { headers }) => {
    if (headers['If-None-Match'] === now.etag) return new Response(null, { status: 304 })
    return new Response(headers.Accept === 'application/vnd.github.raw+json' ? gzipSync(JSON.stringify(now.snapshot)) : '{"content":""}', { headers: { etag: now.etag } })
  })
  return { api, now }
}

describe('readStoredSnapshot', () => {
  const read = async () => (await (await import('./snapshot-source')).readStoredSnapshot()).generated_at

  it('수집기의 저장본을 원본 그대로 받고, 15초 안에는 GitHub 에 다시 묻지 않는다', async () => {
    const { api } = fakeGitHub()
    expect(await read()).toBe('a')
    vi.setSystemTime(14_999)
    await read()
    expect(api).toHaveBeenCalledOnce()
    expect(api.mock.calls[0]).toMatchObject(['https://api.github.com/repos/acttub/ops/contents/src/data/ops-snapshot.json.gz?ref=ops-data', { headers: { Authorization: 'Bearer test-token' } }])
  })

  it('15초가 지나면 ETag 로 묻고, 304 면 이전 값을 쓴다', async () => {
    const { api } = fakeGitHub()
    await read()
    vi.setSystemTime(15_000)
    expect(await read()).toBe('a')
    expect(api).toHaveBeenCalledTimes(2)
    expect(api.mock.calls[1][1].headers['If-None-Match']).toBe('"v1"')
  })

  it('저장본이 바뀌면 새 값을 받는다', async () => {
    const { now } = fakeGitHub()
    await read()
    Object.assign(now, { snapshot: { generated_at: 'b', sections: {} }, etag: '"v2"' })
    vi.setSystemTime(15_000)
    expect(await read()).toBe('b')
  })

  it('GitHub 가 답하지 않으면 10초에 끊고, 다음 요청은 새로 묻는다', async () => {
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockImplementation(() => AbortSignal.abort(new DOMException('시간 초과', 'TimeoutError')))
    answers((_url, { signal }) => { throw signal!.reason })
    await expect(read()).rejects.toMatchObject({ name: 'TimeoutError' })
    expect(timeout).toHaveBeenCalledWith(10_000)
    timeout.mockRestore()
    fakeGitHub()
    expect(await read()).toBe('a')
  })

  it('GitHub 가 실패하면 오류를 던진다(낡은 값을 최신인 척 주지 않는다)', async () => {
    answers(() => new Response('x', { status: 500 }))
    await expect(read()).rejects.toThrow('500')
  })
})

describe('수집기 주소가 없으면 저장소에 요청 파일을 적는다', () => {
  const file = 'https://api.github.com/repos/acttub/ops/contents/ops/refresh-request.json'
  const request = async () => (await import('./snapshot-source')).requestCollect()

  it('있던 파일이면 그 sha 와 함께, 없던 파일이면 sha 없이 쓴다', async () => {
    for (const [old, sha] of [[Response.json({ sha: 'abc' }), 'abc'], [new Response(null, { status: 404 }), undefined]] as const) {
      const api = answers((_url, { method }) => (method === 'PUT' ? new Response(null, { status: 201 }) : old))
      expect(await request()).toBe(true)
      expect(api.mock.calls.map(([url]) => url)).toEqual([`${file}?ref=ops-inbox`, file])
      const { content, ...body } = JSON.parse(api.mock.calls[1][1].body)
      expect(body).toEqual({ message: '리롤 요청', branch: 'ops-inbox', ...(sha && { sha }) })
      expect(JSON.parse(Buffer.from(content, 'base64').toString())).toEqual({ requested_at: '1970-01-01T00:00:00.000Z' })
    }
  })

  it('지금 파일을 못 읽거나 쓰지 못하면 실패로 알린다', async () => {
    const api = answers(() => new Response(null, { status: 503 }))
    expect(await request()).toBe(false)
    expect(api).toHaveBeenCalledOnce()
    answers((_url, { method }) => (method === 'PUT' ? new Response(null, { status: 409 }) : new Response(null, { status: 404 })))
    expect(await request()).toBe(false)
  })
})
