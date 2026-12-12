import { describe, expect, it, vi } from 'vitest'
import { createAppAdImageHandler, createAppAdsHandler } from './app-ads-route'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const KEY = 'ads/banner/0b1c2d3e-0000-4000-8000-00000000abcd.png'
const post = (body: unknown, origin = 'https://ops.acttub.com') =>
  new Request('https://ops.acttub.com/ops/app-ads.json', { method: 'POST', headers: { 'Content-Type': 'application/json', origin }, body: JSON.stringify(body) })
const adRow = { id, kind: 'direct', status: 'paused', slots: ['home_top'], audience: 'all', priority: 0, impressions: 0, clicks: 0 }
const goodAd = { kind: 'direct', slots: ['home_top'], advertiser_name: '한빛연기학원', link_url: 'https://example.com', image_banner: KEY }

describe('광고 관리 라우트', () => {
  it('로그인하지 않으면 운영 API를 부르지 않는다', async () => {
    const call = vi.fn()
    const handler = createAppAdsHandler({ authenticate: async () => false, call, list: call })
    for (const request of [new Request('https://ops.acttub.com/ops/app-ads.json'), post({ action: 'create', ad: goodAd })]) {
      const response = await handler(request)
      expect(response.status).toBe(401)
      expect(response.headers.get('Cache-Control')).toBe('private, no-store')
    }
    expect(call).not.toHaveBeenCalled()
  })

  it('등록은 검사를 통과한 값만 운영 API로 보낸다', async () => {
    const call = vi.fn(async () => adRow)
    const handler = createAppAdsHandler({ authenticate: async () => true, call: call as never })
    const bad = await handler(post({ action: 'create', ad: { ...goodAd, link_url: 'ftp://x' } }))
    expect(bad.status).toBe(422)
    expect(call).not.toHaveBeenCalled()
    const ok = await handler(post({ action: 'create', ad: goodAd }))
    expect(ok.status).toBe(200)
    expect(call).toHaveBeenCalledWith('/ads', { method: 'POST', body: expect.objectContaining({ kind: 'direct', link_url: 'https://example.com' }) })
  })

  it('다른 사이트에서 온 쓰기 요청은 거절한다', async () => {
    const call = vi.fn()
    const handler = createAppAdsHandler({ authenticate: async () => true, call })
    const response = await handler(post({ action: 'status', id, status: 'ended' }, 'https://evil.example'))
    expect(response.status).toBe(403)
    expect(call).not.toHaveBeenCalled()
  })

  it('상태 변경은 상태 하나만 PATCH 하고 잘못된 값은 거절한다', async () => {
    const call = vi.fn(async () => ({ ...adRow, status: 'ended' }))
    const handler = createAppAdsHandler({ authenticate: async () => true, call: call as never })
    expect((await handler(post({ action: 'status', id, status: 'gone' }))).status).toBe(400)
    expect((await handler(post({ action: 'status', id: '../x', status: 'ended' }))).status).toBe(400)
    expect(call).not.toHaveBeenCalled()
    const response = await handler(post({ action: 'status', id, status: 'ended' }))
    expect((await response.json()).ad.status).toBe('ended')
    expect(call).toHaveBeenCalledWith(`/ads/${id}`, { method: 'PATCH', body: { status: 'ended' } })
  })

  it('날짜별 통계는 기간을 검사해 한국 날짜로 보낸다', async () => {
    const call = vi.fn(async () => ({ from: '2026-10-01', to: '2026-10-02', days: [], impressions: 0, clicks: 0 }))
    const handler = createAppAdsHandler({ authenticate: async () => true, call: call as never })
    const bad = await handler(new Request(`https://ops.acttub.com/ops/app-ads.json?action=stats&id=${id}&from=2026-10-05&to=2026-10-01`))
    expect(bad.status).toBe(400)
    const ok = await handler(new Request(`https://ops.acttub.com/ops/app-ads.json?action=stats&id=${id}&from=2026-10-01&to=2026-10-02`))
    expect(ok.status).toBe(200)
    expect(call).toHaveBeenCalledWith(`/ads/${id}/stats`, { query: { from: '2026-10-01', to: '2026-10-02' } })
  })

  it('운영 API가 죽어도 응답에는 토큰이나 내부 내용을 싣지 않는다', async () => {
    const handler = createAppAdsHandler({ authenticate: async () => true, call: (async () => { throw new Error('Bearer secret-token leaked') }) as never })
    const response = await handler(post({ action: 'create', ad: goodAd }))
    expect(response.status).toBe(502)
    expect(JSON.stringify(await response.json())).not.toContain('secret-token')
  })
})

describe('광고 이미지 올리기 라우트', () => {
  const png = (width: number, height: number) => {
    const bytes = new Uint8Array(33)
    bytes.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0)
    bytes.set([0x49, 0x48, 0x44, 0x52], 12)
    new DataView(bytes.buffer).setUint32(16, width)
    new DataView(bytes.buffer).setUint32(20, height)
    return bytes
  }
  const image = (size: string, body: Uint8Array, type = 'image/png') =>
    new Request(`https://ops.acttub.com/ops/app-ads-image.json?size=${size}`, { method: 'POST', headers: { 'Content-Type': type }, body })

  it('규격에 맞는 파일만 올리기 주소를 받아 서버가 대신 올린다', async () => {
    const call = vi.fn(async () => ({ key: KEY, upload_url: 'https://storage.example/put?sig=1' }))
    const upload = vi.fn(async () => new Response(null, { status: 200 }))
    const handler = createAppAdImageHandler({ authenticate: async () => true, call: call as never, upload: upload as never })
    const wrong = await handler(image('BANNER', png(300, 250)))
    expect(wrong.status).toBe(422)
    expect(call).not.toHaveBeenCalled()
    const response = await handler(image('BANNER', png(640, 100)))
    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ key: KEY, width: 640, height: 100 })
    expect(call).toHaveBeenCalledWith('/ad-images', { method: 'POST', body: { size: 'BANNER', width: 640, height: 100, content_type: 'image/png', size_bytes: 33 } })
    expect(upload).toHaveBeenCalledWith('https://storage.example/put?sig=1', expect.objectContaining({ method: 'PUT' }))
  })

  it('형식·용량·인증이 틀리면 운영 API를 부르지 않는다', async () => {
    const call = vi.fn()
    const handler = createAppAdImageHandler({ authenticate: async () => true, call })
    expect((await handler(image('BANNER', png(320, 50), 'image/gif'))).status).toBe(415)
    expect((await handler(image('HUGE', png(320, 50)))).status).toBe(400)
    expect((await handler(image('BANNER', new Uint8Array(2 * 1024 * 1024 + 1)))).status).toBe(413)
    const anonymous = createAppAdImageHandler({ authenticate: async () => false, call })
    expect((await anonymous(image('BANNER', png(320, 50)))).status).toBe(401)
    expect(call).not.toHaveBeenCalled()
  })
})
