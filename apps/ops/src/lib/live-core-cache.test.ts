import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { LIVE_CORE_STALE_MAX_MS, LIVE_CORE_TTL_MS, readLiveCore, resetLiveCoreCacheForTest } from './ops-data'

function fakeApi() {
  let n = 0
  let fail = false
  const pending: Array<() => void> = []
  let hold = false
  const fetchFn = (async () => {
    n += 1
    const value = n
    if (hold) await new Promise<void>((resolve) => pending.push(resolve))
    if (fail) return new Response('x', { status: 503 })
    return new Response(JSON.stringify({ metrics: [], as_of: `v${value}` }), { status: 200 })
  }) as unknown as typeof fetch
  return {
    fetchFn,
    get calls() { return n },
    setFail(v: boolean) { fail = v },
    setHold(v: boolean) { hold = v },
    release() { pending.splice(0).forEach((resolve) => resolve()) },
  }
}

const flush = () => new Promise((resolve) => setTimeout(resolve, 0))

describe('readLiveCore 캐시', () => {
  beforeEach(() => resetLiveCoreCacheForTest())
  afterEach(() => vi.unstubAllEnvs())

  it('OPS_TEAM_ACTORS 의 팀 가명을 요청 때 읽어 제외 목록으로 보낸다', async () => {
    vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [{ actor: 'aaaaaaaa', who: '테스트' }, { actor: 'bbbbbbbb', who: '테스트' }] }))
    const urls: string[] = []
    const fetchFn = (async (url: string) => {
      urls.push(String(url))
      return new Response(JSON.stringify({ metrics: [] }), { status: 200 })
    }) as unknown as typeof fetch
    await readLiveCore({ fetch: fetchFn, now: () => 0, token: 'tok' })
    expect(new URL(urls[0]).searchParams.get('exclude_actors')).toBe('aaaaaaaa,bbbbbbbb')
  })

  it('ACTTUB_API_BASE 가 있으면 그 주소의 API 를 부른다', async () => {
    vi.stubEnv('ACTTUB_API_BASE', 'http://api:8080/')
    const urls: string[] = []
    const fetchFn = (async (url: string) => {
      urls.push(String(url))
      return new Response(JSON.stringify({ metrics: [] }), { status: 200 })
    }) as unknown as typeof fetch
    await readLiveCore({ fetch: fetchFn, now: () => 0, token: 'tok' })
    expect(urls).toEqual(['http://api:8080/v2/admin/ops-core'])
  })

  it('토큰이 없으면 부르지 않는다', async () => {
    const api = fakeApi()
    expect(await readLiveCore({ fetch: api.fetchFn, token: null })).toBeNull()
    expect(api.calls).toBe(0)
  })

  it('값이 없으면 기다려서 받고, 1분 안에는 다시 부르지 않는다', async () => {
    const api = fakeApi()
    let t = 0
    const deps = { fetch: api.fetchFn, now: () => t, token: 'tok' }
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    t += LIVE_CORE_TTL_MS - 1
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    expect(api.calls).toBe(1)
  })

  it('1분~5분 사이면 직전 값을 바로 주고 새 값은 뒤에서 받는다', async () => {
    const api = fakeApi()
    let t = 0
    const deps = { fetch: api.fetchFn, now: () => t, token: 'tok' }
    await readLiveCore(deps)
    t += LIVE_CORE_TTL_MS
    api.setHold(true)
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    expect(api.calls).toBe(2)
    // 뒤에서 받는 중에 또 와도 한 번만 부른다
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    expect(api.calls).toBe(2)
    api.release()
    await flush(); await flush()
    expect((await readLiveCore(deps))?.as_of).toBe('v2')
  })

  it('5분이 넘으면 예전처럼 새 값을 기다린다', async () => {
    const api = fakeApi()
    let t = 0
    const deps = { fetch: api.fetchFn, now: () => t, token: 'tok' }
    await readLiveCore(deps)
    t += LIVE_CORE_STALE_MAX_MS
    expect((await readLiveCore(deps))?.as_of).toBe('v2')
  })

  it('뒤에서 받다 실패해도 직전 값을 유지하고 다음 요청이 다시 시도한다', async () => {
    const api = fakeApi()
    let t = 0
    const deps = { fetch: api.fetchFn, now: () => t, token: 'tok' }
    await readLiveCore(deps)
    t += LIVE_CORE_TTL_MS
    api.setFail(true)
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    await flush(); await flush()
    api.setFail(false)
    expect((await readLiveCore(deps))?.as_of).toBe('v1')
    await flush(); await flush()
    expect((await readLiveCore(deps))?.as_of).toBe('v3')
  })

  it('값이 없을 때 실패하면 오류를 그대로 던진다(화면이 사유를 적는다)', async () => {
    const api = fakeApi()
    api.setFail(true)
    await expect(readLiveCore({ fetch: api.fetchFn, now: () => 0, token: 'tok' })).rejects.toThrow('503')
  })
})
