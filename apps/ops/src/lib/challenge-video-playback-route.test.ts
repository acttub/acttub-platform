import { describe, expect, it, vi } from 'vitest'
import { createChallengeVideoPlaybackHandler } from './challenge-video-playback-route'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const request = (value = id) => new Request(`https://ops.acttub.com/ops/challenge-video-playback.json?id=${encodeURIComponent(value)}`)

describe('챌린지 영상 재생 라우트', () => {
  it('인증 실패 시 운영 API를 호출하지 않는다', async () => {
    const readPlayback = vi.fn()
    const handler = createChallengeVideoPlaybackHandler({ authenticate: async () => false, readPlayback })
    const response = await handler(request())
    expect(response.status).toBe(401)
    expect(readPlayback).not.toHaveBeenCalled()
    expect(response.headers.get('Cache-Control')).toBe('private, no-store')
    expect(response.headers.get('Referrer-Policy')).toBe('no-referrer')
    expect(response.headers.get('X-Content-Type-Options')).toBe('nosniff')
    expect(response.headers.get('X-Robots-Tag')).toBe('noindex, nofollow')
  })

  it('인증을 먼저 끝낸 뒤 식별자를 검증하고 재생 주소를 요청한다', async () => {
    const order: string[] = []
    const handler = createChallengeVideoPlaybackHandler({
      authenticate: async () => { order.push('auth'); return true },
      readPlayback: async received => { order.push(`fetch:${received}`); return { playback_url: 'https://media.example.test/video', expires_in: 600 } },
    })
    const response = await handler(request())
    expect(order).toEqual(['auth', `fetch:${id}`])
    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ playback_url: 'https://media.example.test/video', expires_in: 600 })
  })

  it('잘못된 식별자도 인증 후 거부하며 운영 API는 호출하지 않는다', async () => {
    const order: string[] = []
    const readPlayback = vi.fn()
    const handler = createChallengeVideoPlaybackHandler({
      authenticate: async () => { order.push('auth'); return true },
      readPlayback,
    })
    const response = await handler(request('../secret'))
    expect(order).toEqual(['auth'])
    expect(response.status).toBe(400)
    expect(readPlayback).not.toHaveBeenCalled()
  })

  it('예상하지 못한 서버 예외의 민감한 내용은 응답에 넣지 않는다', async () => {
    const handler = createChallengeVideoPlaybackHandler({
      authenticate: async () => true,
      readPlayback: async () => { throw new Error('signed_url=https://secret.example.test') },
    })
    const response = await handler(request())
    expect(response.status).toBe(502)
    expect(await response.json()).toEqual({ error: '챌린지 영상 요청을 처리하지 못했습니다.' })
  })
})
