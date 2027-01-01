import { z } from 'astro/zod'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { adminRead, alias, id, load, unique } from './schema'

const read = (options = {}) => adminRead('/things', z.object({ actor: alias }), { subject: '자료', ...options })
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('운영 API 읽기', () => {
  it('서버 인증을 붙이고 캐시와 리디렉션을 막으며, 적지 않은 칸은 버린다', async () => {
    const { call } = fakeApi({ actor: '배우 1234ABCD', raw_user_id: '노출 금지' }, { token: 'server-only-token' })
    expect(await read({ query: { limit: 5, exclude_actors: ['aaaaaaaa', 'bbbbbbbb'] } })).toEqual({ actor: '1234abcd' })
    expect(String(call().url)).toBe('https://acttub.com/v2/admin/things?limit=5&exclude_actors=aaaaaaaa%2Cbbbbbbbb')
    expect(call().headers.get('Authorization')).toBe('Bearer server-only-token')
    expect(call().headers.get('Accept')).toBe('application/json')
    expect(call().init).toMatchObject({ cache: 'no-store', redirect: 'error' })
  })

  it('모양이 다르거나 실패하면 까닭을 적은 오류로 던지고, 받은 본문은 옮기지 않는다', async () => {
    fakeApi({ actor: 'user@example.com' })
    await expect(read()).rejects.toThrow('자료 응답 형식이 올바르지 않습니다.')
    await expect(read({ invalid: '모양이 다르다' })).rejects.toThrow('모양이 다르다')
    for (const status of [401, 500]) {
      fakeApi('민감한 본문', { status })
      await expect(read()).rejects.toThrow(`자료 요청에 실패했습니다. (HTTP ${status})`)
    }
    fakeApi({}, { status: 404 })
    await expect(read()).rejects.toThrow('아직 운영에 배포되지 않았습니다')
    await expect(read({ messages: { 404: '없습니다.' } })).rejects.toThrow('없습니다.')
  })

  it('토큰이 없으면 부르지 않는다', async () => {
    const { api } = fakeApi({}, { token: '' })
    await expect(read()).rejects.toThrow('서버 인증 설정')
    expect(api).not.toHaveBeenCalled()
  })

  it('15초가 지나면 끊고, 연결 예외의 내용은 숨긴다', async () => {
    const late = new AbortController()
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(late.signal)
    fakeApi((init: RequestInit) => new Promise((_, reject) => {
      init.signal!.addEventListener('abort', () => reject(new Error('Authorization: secret-token')))
    }))
    const rejection = expect(read()).rejects.toThrow('15초')
    late.abort()
    await rejection
    expect(timeout).toHaveBeenCalledWith(15_000)
    timeout.mockRestore()
    fakeApi(() => Promise.reject(new Error('Authorization: secret-token')))
    await expect(read()).rejects.toThrow('자료 서버에 연결하지 못했습니다.')
  })
})

it('load 는 결과나 까닭을 주고, 우리가 적지 않은 오류 글은 옮기지 않는다', async () => {
  expect(await load(async () => 1, '실패')).toEqual({ data: 1, error: null })
  expect(await load(async () => { throw new Error('signed_url=https://secret.example.test') }, '실패')).toEqual({ data: null, error: '실패' })
})

it('식별자·가명·겹친 id 를 가린다', () => {
  expect(id.parse('00112233-4455-6677-8899-AABBCCDDEEFF')).toBe('00112233-4455-6677-8899-aabbccddeeff')
  for (const bad of ['../secret', '00112233', undefined]) expect(id.safeParse(bad).success).toBe(false)
  expect(['1234abcd', '배우 1234ABCD'].map((value) => alias.parse(value))).toEqual(['1234abcd', '1234abcd'])
  for (const bad of ['배우 1234abc', 'user@example.com', '']) expect(alias.safeParse(bad).success).toBe(false)
  expect(unique([{ id: 'a' }, { id: 'a' }])).toBe(false)
})
