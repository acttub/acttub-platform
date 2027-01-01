import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { GET } from './playback'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const good = { playback_url: 'https://media.example.test/v.mp4?sig=1', expires_in: 600 }
const get = (kind: string, query = `?id=${id}`) => GET({ params: { kind }, url: new URL(`https://ops.acttub.com/ops/${kind}-playback.json${query}`) } as never)
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe.each([
  ['challenge-video', 'challenge-videos', '영상', '조회 대상에서 제외된 참여작', '챌린지 영상 요청을 처리하지 못했습니다.'],
  ['reading', 'reading-recordings', '녹음', '조회 대상에서 제외되었습니다', '리딩 요청을 처리하지 못했습니다.'],
  ['upload', 'upload-only-videos', '영상', '보관함에서 지웠거나', '영상 요청을 처리하지 못했습니다.'],
])('%s 재생 주소', (kind, path, what, missing, failure) => {
  it('팀 가명을 붙여 운영 API 에서 10분짜리 주소를 받아 준다', async () => {
    const { call } = fakeApi(good)
    const response = await get(kind, `?id=${id.toUpperCase()}`)
    expect([response.status, await response.json()]).toEqual([200, good])
    expect(String(call().url)).toBe(`https://acttub.com/v2/admin/${path}/${id}/playback?exclude_actors=aaaaaaaa%2Cbbbbbbbb`)
  })

  it('식별자가 아니면 운영 API 를 부르지 않는다', async () => {
    const { api } = fakeApi(good)
    for (const query of ['?id=../secret', '']) {
      const response = await get(kind, query)
      expect([response.status, await response.json()]).toEqual([400, { error: `올바르지 않은 ${what} 요청입니다.` }])
    }
    expect(api).not.toHaveBeenCalled()
  })

  it('없는 자료는 까닭을 말하고, 예상 못 한 오류의 내용은 옮기지 않는다', async () => {
    fakeApi({}, { status: 404 })
    expect((await (await get(kind)).json()).error).toContain(missing)
    vi.stubEnv('OPS_TEAM_ACTORS', 'signed_url=https://secret.example.test')
    const response = await get(kind)
    expect([response.status, await response.json()]).toEqual([502, { error: failure }])
  })
})

it('https 가 아니거나, 계정이 섞였거나, 10분짜리가 아닌 주소는 주지 않는다', async () => {
  for (const change of [
    { playback_url: 'javascript:alert(1)' }, { playback_url: 'http://media.example.test/v' }, { playback_url: 'https://user:pass@media.example.test/v' },
    { playback_url: `https://media.example.test/${'a'.repeat(9000)}` }, { expires_in: 300 }, { expires_in: undefined },
  ]) {
    fakeApi({ ...good, ...change })
    const response = await get('challenge-video')
    expect([response.status, (await response.json()).error]).toEqual([502, '챌린지 영상 재생 주소 응답 형식이 올바르지 않습니다.'])
  }
})

it('없는 종류는 404 다', async () => {
  expect((await get('secret')).status).toBe(404)
})
