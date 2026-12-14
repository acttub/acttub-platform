import { describe, expect, it, vi } from 'vitest'
import { createUploadPlaybackHandler, readUploadPlayback, signUploads, uploadPlaybackErrorMessage } from './upload-playback'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const request = (value = id) => new Request(`https://ops.acttub.com/ops/upload-playback.json?id=${encodeURIComponent(value)}`)
const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })

describe('업로드만 한 영상 재생 주소', () => {
  it('팀 가명을 붙여 운영 API 를 부르고 600초 https 주소만 받는다', async () => {
    const fetcher = vi.fn(async () => ok({ playback_url: 'https://media.example.test/v.mp4?sig=1', expires_in: 600 }))
    const result = await readUploadPlayback(id.toUpperCase(), fetcher as any, 'token', 1000, () => ['1234abcd', 'deadbeef'])
    expect(result).toEqual({ playback_url: 'https://media.example.test/v.mp4?sig=1', expires_in: 600 })
    const [url, init] = fetcher.mock.calls[0] as unknown as [URL, RequestInit]
    expect(String(url)).toBe(`https://acttub.com/v2/admin/upload-only-videos/${id}/playback?exclude_actors=1234abcd%2Cdeadbeef`)
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer token')
    expect(init.redirect).toBe('error')
  })

  it('404·형식 오류·토큰 없음은 이유를 알려 주는 오류로 바꾼다', async () => {
    const notFound = vi.fn(async () => new Response('{}', { status: 404 }))
    await expect(readUploadPlayback(id, notFound as any, 'token', 1000, () => [])).rejects.toThrow('보관함에서 지웠거나')
    const badShape = vi.fn(async () => ok({ playback_url: 'http://insecure.test/v.mp4', expires_in: 600 }))
    await expect(readUploadPlayback(id, badShape as any, 'token', 1000, () => [])).rejects.toThrow('형식')
    const never = vi.fn()
    await expect(readUploadPlayback(id, never as any, '', 1000, () => [])).rejects.toThrow('인증 설정')
    await expect(readUploadPlayback('../x', never as any, 'token', 1000, () => [])).rejects.toThrow('식별자')
    expect(never).not.toHaveBeenCalled()
  })

  it('연결 예외의 원문(서명 주소 등)은 내보내지 않는다', async () => {
    const boom = vi.fn(async () => { throw new Error('https://secret.example.test/?sig=abc') })
    const error = await readUploadPlayback(id, boom as any, 'token', 1000, () => []).catch(e => e)
    expect(uploadPlaybackErrorMessage(error)).toBe('영상 재생 주소 서버에 연결하지 못했습니다.')
    expect(uploadPlaybackErrorMessage(new Error('signed_url=https://secret'))).toBe('영상 요청을 처리하지 못했습니다.')
  })
})

describe('화면용 재생 주소 묶음', () => {
  it('중복 없이 동시 개수를 지키며 받고, 실패한 칸만 이유를 남긴다', async () => {
    let running = 0
    let peak = 0
    const read = vi.fn(async (value: string) => {
      running += 1
      peak = Math.max(peak, running)
      await new Promise(resolve => setTimeout(resolve, 5))
      running -= 1
      if (value === 'bad') throw new Error('signed_url=https://secret')
      return { playback_url: `https://media.example.test/${value}`, expires_in: 600 as const }
    })
    const result = await signUploads(['a', 'b', 'a', 'c', 'bad', 'd'], read, 2)
    expect(read).toHaveBeenCalledTimes(5)
    expect(peak).toBeLessThanOrEqual(2)
    expect(result.get('a')).toEqual({ url: 'https://media.example.test/a' })
    expect(result.get('bad')).toEqual({ error: '영상 요청을 처리하지 못했습니다.' })
    expect(result.size).toBe(5)
  })

  it('빈 목록이면 부르지 않는다', async () => {
    const read = vi.fn()
    expect((await signUploads([], read as any)).size).toBe(0)
    expect(read).not.toHaveBeenCalled()
  })
})

describe('업로드만 한 영상 재생 라우트', () => {
  it('인증 실패 시 운영 API 를 호출하지 않는다', async () => {
    const readPlayback = vi.fn()
    const response = await createUploadPlaybackHandler({ authenticate: async () => false, readPlayback })(request())
    expect(response.status).toBe(401)
    expect(readPlayback).not.toHaveBeenCalled()
    expect(response.headers.get('Cache-Control')).toBe('private, no-store')
    expect(response.headers.get('Referrer-Policy')).toBe('no-referrer')
  })

  it('인증 뒤 식별자를 검증하고 재생 주소를 돌려준다', async () => {
    const order: string[] = []
    const handler = createUploadPlaybackHandler({
      authenticate: async () => { order.push('auth'); return true },
      readPlayback: async received => { order.push(`fetch:${received}`); return { playback_url: 'https://media.example.test/v', expires_in: 600 } },
    })
    const response = await handler(request())
    expect(order).toEqual(['auth', `fetch:${id}`])
    expect(await response.json()).toEqual({ playback_url: 'https://media.example.test/v', expires_in: 600 })
    const bad = await handler(request('../secret'))
    expect(bad.status).toBe(400)
    expect(order).toEqual(['auth', `fetch:${id}`, 'auth'])
  })

  it('예상하지 못한 예외의 민감한 내용은 응답에 넣지 않는다', async () => {
    const handler = createUploadPlaybackHandler({
      authenticate: async () => true,
      readPlayback: async () => { throw new Error('signed_url=https://secret.example.test') },
    })
    const response = await handler(request())
    expect(response.status).toBe(502)
    expect(await response.json()).toEqual({ error: '영상 요청을 처리하지 못했습니다.' })
  })
})
