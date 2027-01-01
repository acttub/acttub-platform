import { afterEach, describe, expect, it, vi } from 'vitest'
import { AdminApiError, adminErrorMessage, adminFetch, type AdminOptions } from './admin-api'

const answer = (body: unknown, status = 200) => vi.fn(async (_url: URL, _init: RequestInit) => Response.json(body, { status }))
const call = (request: unknown, options: Partial<AdminOptions> = {}, token = 'secret-token') => {
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', token)
  vi.stubGlobal('fetch', request)
  return adminFetch('/things', { subject: '댓글', ...options })
}
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

describe('adminFetch', () => {
  it('토큰과 조건을 붙여 부르고, 비어 있는 조건은 보내지 않는다', async () => {
    const request = answer({ ok: true })
    expect(await call(request, { query: { limit: 50, team: false, exclude_actors: ['aaaaaaaa', 'bbbbbbbb'], ids: [], who: undefined } })).toEqual({ ok: true })
    const [url, init] = request.mock.calls[0]
    expect(String(url)).toBe('https://acttub.com/v2/admin/things?limit=50&team=false&exclude_actors=aaaaaaaa%2Cbbbbbbbb')
    expect(init).toMatchObject({ method: 'GET', cache: 'no-store', redirect: 'error', headers: { Authorization: 'Bearer secret-token' } })
    expect(init.body).toBeUndefined()
  })

  it('본문은 JSON 으로, 파일 폼은 그대로 보낸다', async () => {
    const request = answer({})
    const form = new FormData()
    await call(request, { method: 'POST', body: { a: 1 } })
    await call(request, { method: 'POST', body: form })
    expect(request.mock.calls[0][1]).toMatchObject({ body: '{"a":1}', headers: { 'Content-Type': 'application/json' } })
    expect(request.mock.calls[1][1].body).toBe(form)
    expect(request.mock.calls[1][1].headers).not.toHaveProperty('Content-Type')
  })

  it('토큰이 없으면 부르지 않는다', async () => {
    const request = answer({})
    await expect(call(request, {}, '')).rejects.toThrow('댓글 요청에 쓸 서버 열쇠가 설정되지 않았어요.')
    expect(request).not.toHaveBeenCalled()
  })

  it('실패한 상태를 기능이 정한 문구로, 없으면 공통 문구로 바꾸고 상태를 남긴다', async () => {
    const messages = { gone_away: '지워졌습니다.', 409: '겹칩니다.' }
    const failed = (status: number, body: unknown = '민감한 본문') => call(answer(body, status), { messages }).catch((error) => error as AdminApiError)
    expect(await failed(404, { detail: 'gone_away' })).toMatchObject({ message: '지워졌습니다.', status: 404 })
    expect(await failed(409)).toMatchObject({ message: '겹칩니다.', status: 409 })
    expect(await failed(405)).toMatchObject({ message: '댓글 기능이 아직 운영 서버에 없어요.', status: 405 })
    expect(await failed(500)).toMatchObject({ message: '댓글 요청을 서버가 처리하지 못했어요. (HTTP 500)', status: 500 })
    expect(await failed(422, { detail: [{ loc: ['body', 'link_url'], msg: 'Value error, bad' }] })).toMatchObject({ message: '입력을 확인해 주세요 (link_url): bad' })
  })

  it('답이 없거나 끊기거나 JSON 이 아니면 까닭을 나눠 알리고 예외 원문은 감춘다', async () => {
    const late = new AbortController()
    const timeout = vi.spyOn(AbortSignal, 'timeout').mockReturnValue(late.signal)
    const cut = (init: RequestInit) => new Promise<never>((_, reject) => init.signal!.addEventListener('abort', () => reject(new Error('Bearer secret-token'))))
    const noAnswer = vi.fn(async (_url: URL, init: RequestInit) => cut(init))
    const halfAnswer = async (_url: URL, init: RequestInit) => ({ ok: true, json: () => cut(init) })
    const slow = [noAnswer, halfAnswer].map((request) => expect(call(request)).rejects.toThrow('댓글 요청이 15초 안에 끝나지 않았어요.'))
    await Promise.resolve() // 둘 다 답을 기다리기 시작한 뒤에 끊는다
    late.abort()
    await Promise.all(slow)
    expect(timeout).toHaveBeenCalledWith(15_000)
    expect(noAnswer.mock.calls[0][1].signal).toBe(late.signal)
    timeout.mockRestore()
    await expect(call(async () => { throw new Error('Bearer secret-token') })).rejects.toThrow('댓글 서버에 연결하지 못했어요.')
    await expect(call(async () => new Response('<html>'))).rejects.toThrow('댓글 응답을 읽지 못했어요.')
  })
})

it('adminErrorMessage 는 우리가 적은 문구만 내보낸다', () => {
  expect(adminErrorMessage(new AdminApiError('겹칩니다.'), '실패')).toBe('겹칩니다.')
  expect(adminErrorMessage(new Error('Authorization: secret-token'), '실패')).toBe('실패')
  expect(adminErrorMessage('문자열 예외', '실패')).toBe('실패')
})
