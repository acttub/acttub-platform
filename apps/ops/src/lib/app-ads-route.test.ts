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
  it('종류부터 순서대로 첫 오류만 돌려주고 등록하지 않는다', async () => {
    const { api } = fakeApi(adRow)
    const bad = { priority: -1, share_percent: '1.5', start_date: '2026-11-02', end_date: '2026-11-01', image_banner: 'x' }
    const cases = [
      [null, '광고 값이 없습니다.'],
      [[], '종류는 직접 또는 우리 앱이어야 합니다.'],
      [bad, '종류는 직접 또는 우리 앱이어야 합니다.'],
      [{ ...bad, kind: 'direct' }, '우선순위는 0~1000 사이 정수입니다.'],
      [{ ...bad, kind: 'direct', priority: 0 }, '노출 비율은 0~100 사이 정수입니다.'],
      [{ ...goodAd, share_percent: '1.5' }, '노출 비율은 0~100 사이 정수입니다.'],
      [{ ...bad, kind: 'house', priority: 0, share_percent: 0, end_date: '2026-02-30' }, '날짜는 YYYY-MM-DD 형식입니다.'],
      [{ ...bad, kind: 'house', priority: 0, share_percent: 0 }, '종료일이 시작일보다 앞입니다.'],
      [{ kind: 'direct', image_banner: 'x' }, '이미지는 올린 파일이어야 합니다.'],
      [{ kind: 'direct' }, '광고주 이름을 적어 주세요.'],
      [{ kind: 'house' }, '앱 안 경로는 / 로 시작해야 합니다. 예: /pro'],
      [{ kind: 'house', app_path: '/pro' }, '이미지나 문구(제목) 중 하나는 필요합니다.'],
    ] as const
    for (const [ad, error] of cases) {
      const response = await post({ action: 'create', ad })
      expect([response.status, await response.json()]).toEqual([422, { error }])
    }
    expect(api).not.toHaveBeenCalled()
  })

  it('같은 날의 시작과 끝, 중복 칸과 빈 값을 정리한 본문만 보낸다', async () => {
    const { call } = fakeApi(adRow)
    const ad = { ...goodAd, slots: ['home_top', 1, 'home_top', ''], priority: '3', share_percent: null, app_path: '/pro',
      audience: 'bad', status: 'bad', start_date: ' 2026-11-01 ', end_date: '2026-11-01', extra: 'x' }
    expect((await post({ action: 'create', ad })).status).toBe(200)
    expect(JSON.parse(String(call().init.body))).toEqual({
      ...goodAd, slots: ['home_top', ''], priority: 3, share_percent: 100, app_path: null, audience: 'all',
      headline: null, body: null, starts_at: '2026-10-31T15:00:00.000Z', ends_at: '2026-11-01T15:00:00.000Z',
      image_large_banner: null, image_medium_rectangle: null,
    })
  })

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

  it('읽지 못한 JPEG·PNG·WebP는 422로 거절하고 저장을 시작하지 않는다', async () => {
    const { api } = fakeApi({})
    const broken = png(320, 50)
    broken[4] = 0
    const lossless = Buffer.from('ffd8ffe000040000ffc3000b080032014003000000', 'hex')
    const arithmetic = Buffer.from('ffd8ffe000040000ffc90011080032014003012200021101031101', 'hex')
    const padded = Buffer.from('ffd8ffe000040000ffffc00011080032014003012200021101031101', 'hex')
    const webp = Buffer.from('524946461600000057454250565038580a000000010000003f0100310000', 'hex')
    for (const [bytes, type] of [
      [lossless, 'image/jpeg'], [arithmetic, 'image/jpeg'], [padded, 'image/jpeg'],
      [broken, 'image/png'], [webp, 'image/webp'],
    ] as const) {
      const response = await send('BANNER', bytes, type)
      expect([response.status, await response.json()]).toEqual([422, { error: '이미지 크기를 읽지 못했습니다. 파일을 확인해 주세요.' }])
    }
    expect(api).not.toHaveBeenCalled()
  })

  it('신고 형식·용량·규격 오류를 구분하고 정확히 2 MiB까지 받는다', async () => {
    const { api } = fakeApi((init: RequestInit) => init.method === 'PUT' ? new Response() : Response.json({ key: KEY, upload_url: 'https://storage.example/put' }))
    const limit = 2 * 1024 * 1024
    const large = new Uint8Array(limit + 1)
    large.set(png(320, 50))
    for (const [body, type, status, error] of [
      [large, 'image/png', 413, '이미지는 2MB까지 올릴 수 있습니다.'],
      [large, 'image/gif', 415, '이미지는 PNG·JPEG·WebP만 올릴 수 있습니다.'],
      [new Uint8Array(), 'image/png', 400, '파일이 비어 있습니다.'],
      [png(320, 50), 'image/jpeg', 422, '이미지 크기를 읽지 못했습니다. 파일을 확인해 주세요.'],
      [png(640, 150), 'image/png', 422, '배너 320×50 이미지여야 합니다. 올린 파일은 640×150 입니다. (2~4배 크기도 됩니다)'],
    ] as const) {
      const response = await send('BANNER', body, type)
      expect([response.status, await response.json()]).toEqual([status, { error }])
    }
    expect((await send('HUGE', png(320, 50))).status).toBe(400)
    expect(api).not.toHaveBeenCalled()
    expect((await send('BANNER', large.subarray(0, limit))).status).toBe(200)
    expect(api).toHaveBeenCalledTimes(2)
  })

  it('저장소가 받지 않으면 까닭과 상태를 알린다', async () => {
    fakeApi((init: RequestInit) => init.method === 'PUT' ? new Response(null, { status: 403 }) : Response.json({ key: KEY, upload_url: 'https://storage.example/put?sig=1' }))
    const response = await send('BANNER', png(320, 50))
    expect([response.status, await response.json()]).toEqual([502, { error: '이미지를 저장소에 올리지 못했습니다 (403).' }])
  })
})
