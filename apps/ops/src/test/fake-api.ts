import { vi } from 'vitest'

export const TEAM_ACTORS = { actors: [{ actor: 'aaaaaaaa', who: '테스트' }, { actor: '배우 bbbbbbbb', who: '테스트' }] }

/** 운영 API 를 흉내 낸다. 부른 주소와 헤더는 돌려받은 mock 의 `calledWith` 로 본다. */
export function fakeApi(reply: unknown, { status = 200, token = 'token' } = {}) {
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', token)
  vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify(TEAM_ACTORS))
  const api = vi.fn<typeof fetch>(async (_url, init) => (typeof reply === 'function' ? reply(init) : Response.json(reply, { status })))
  vi.stubGlobal('fetch', api)
  const call = () => {
    const [url, init] = api.mock.calls[0]
    return { url: new URL(String(url)), init: init!, headers: new Headers(init!.headers) }
  }
  return { api, call }
}
