import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { GET, POST, postImage } from './app-ads-route'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const KEY = 'ads/banner/0b1c2d3e-0000-4000-8000-00000000abcd.png'
const at = (request: Request) => ({ request, url: new URL(request.url) }) as never
const get = async (query: string) => GET(at(new Request(`https://ops.acttub.com/ops/app-ads.json${query}`)))
const post = async (body: unknown, origin = 'https://ops.acttub.com') =>
  POST(at(new Request('https://ops.acttub.com/ops/app-ads.json', { method: 'POST', headers: { 'Content-Type': 'application/json', origin }, body: JSON.stringify(body) })))
const adRow = { id, kind: 'direct', status: 'paused', slots: ['home_top'], audience: 'all', priority: 0, impressions: 0, clicks: 0 }
const goodAd = { kind: 'direct', slots: ['home_top'], advertiser_name: '한빛연기학원', link_url: 'https://example.com', image_banner: KEY }
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('광고 관리 라우트', () => {
  it('등록은 검사를 통과한 값만 운영 API로 보낸다', async () => {
    const { api, call } = fakeApi(adRow)
    expect((await post({ action: 'create', ad: { ...goodAd, link_url: 'ftp://x' } })).status).toBe(422)
    expect(api).not.toHaveBeenCalled()
    expect((await post({ action: 'create', ad: goodAd })).status).toBe(200)
    expect([call().url.pathname, call().init.method]).toEqual(['/v2/admin/ads', 'POST'])
    expect(JSON.parse(String(call().init.body))).toMatchObject({ kind: 'direct', link_url: 'https://example.com' })
  })

  it('수정은 그 광고에 PATCH 한다. 식별자가 틀리면 값보다 먼저 거절한다', async () => {
    const { api, call } = fakeApi(adRow)
    expect((await post({ action: 'update', id: '../x', ad: {} })).status).toBe(400)
    expect((await post({ action: 'update', id, ad: {} })).status).toBe(422)
    expect(api).not.toHaveBeenCalled()
    expect((await post({ action: 'update', id, ad: goodAd })).status).toBe(200)
    expect([call().url.pathname, call().init.method]).toEqual([`/v2/admin/ads/${id}`, 'PATCH'])
  })

  it('다른 사이트에서 온 쓰기 요청은 거절한다', async () => {
    const { api } = fakeApi(adRow)
    expect((await post({ action: 'status', id, status: 'ended' }, 'https://evil.example')).status).toBe(403)
    expect(api).not.toHaveBeenCalled()
  })

  it('상태 변경은 상태 하나만 PATCH 하고 잘못된 값은 거절한다', async () => {
    const { api, call } = fakeApi({ ...adRow, status: 'ended' })
    expect((await post({ action: 'status', id, status: 'gone' })).status).toBe(400)
    expect((await post({ action: 'status', id: '../x', status: 'ended' })).status).toBe(400)
    expect((await post({ action: 'toString', id })).status).toBe(400)
    expect((await post(null)).status).toBe(400)
    expect(api).not.toHaveBeenCalled()
    const response = await post({ action: 'status', id, status: 'ended' })
    expect((await response.json()).ad.status).toBe('ended')
    expect([call().url.pathname, call().init.method, call().init.body]).toEqual([`/v2/admin/ads/${id}`, 'PATCH', '{"status":"ended"}'])
  })

  it('날짜별 통계는 기간을 검사해 한국 날짜로 보낸다', async () => {
    const { api, call } = fakeApi({ from: '2026-10-01', to: '2026-10-02', days: [], impressions: 0, clicks: 0 })
    for (const bad of ['', '?action=stats&id=x', `?action=stats&id=${id}&from=2026-10-05&to=2026-10-01`, `?action=stats&id=${id}&from=2026-02-30&to=2026-10-01`]) {
      expect((await get(bad)).status, bad).toBe(400)
    }
    expect(api).not.toHaveBeenCalled()
    expect((await get(`?action=stats&id=${id}&from=2026-10-01&to=2026-10-02`)).status).toBe(200)
    expect(call().url.pathname + call().url.search).toBe(`/v2/admin/ads/${id}/stats?from=2026-10-01&to=2026-10-02`)
  })

  it('기간을 비우면 오늘까지 30일이다', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-10-28T15:30:00Z') })
    const { call } = fakeApi({})
    await get(`?action=stats&id=${id}`)
    vi.useRealTimers()
    expect(call().url.search).toBe('?from=2026-09-30&to=2026-10-29')
  })

  it('운영 API가 죽어도 응답에는 토큰이나 내부 내용을 싣지 않는다', async () => {
    fakeApi(() => { throw new Error('Bearer secret-token leaked') })
    const response = await post({ action: 'create', ad: goodAd })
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
  const send = async (size: string, body: BodyInit, type = 'image/png') =>
    postImage(at(new Request(`https://ops.acttub.com/ops/app-ads-image.json?size=${size}`, { method: 'POST', headers: { 'Content-Type': type }, body })))

  it('규격에 맞는 파일만 올리기 주소를 받아 서버가 대신 올린다', async () => {
    const { api, call } = fakeApi((init: RequestInit) => init.method === 'PUT' ? new Response() : Response.json({ key: KEY, upload_url: 'https://storage.example/put?sig=1' }))
    expect((await send('BANNER', png(300, 250))).status).toBe(422)
    expect(api).not.toHaveBeenCalled()
    const response = await send('BANNER', png(640, 100))
    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ key: KEY, width: 640, height: 100 })
    expect([call().url.pathname, JSON.parse(String(call().init.body))]).toEqual(['/v2/admin/ad-images', { size: 'BANNER', width: 640, height: 100, content_type: 'image/png', size_bytes: 33 }])
    expect(api).toHaveBeenLastCalledWith('https://storage.example/put?sig=1', expect.objectContaining({ method: 'PUT' }))
  })

  it('저장소가 받지 않으면 까닭과 상태를 알린다', async () => {
    fakeApi((init: RequestInit) => init.method === 'PUT' ? new Response(null, { status: 403 }) : Response.json({ key: KEY, upload_url: 'https://storage.example/put?sig=1' }))
    const response = await send('BANNER', png(320, 50))
    expect([response.status, await response.json()]).toEqual([502, { error: '이미지를 저장소에 올리지 못했습니다 (403).' }])
  })

  it('형식·용량·규격 이름이 틀리면 운영 API를 부르지 않는다', async () => {
    const { api } = fakeApi({})
    expect((await send('BANNER', png(320, 50), 'image/gif')).status).toBe(415)
    expect((await send('HUGE', png(320, 50))).status).toBe(400)
    expect((await send('BANNER', new Uint8Array())).status).toBe(400)
    expect((await send('BANNER', new Uint8Array(2 * 1024 * 1024 + 1))).status).toBe(413)
    expect(api).not.toHaveBeenCalled()
  })
})
