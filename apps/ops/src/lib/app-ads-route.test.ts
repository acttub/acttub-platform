import { afterEach, describe, expect, it, vi } from 'vitest'
import { POST } from '../pages/ops/app-ads.json'
import { fakeApi } from '../test/fake-api'
import { press } from '../test/press'
import { postImage } from './app-ads-route'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const KEY = 'ads/banner/0b1c2d3e-0000-4000-8000-00000000abcd.png'
const at = (request: Request) => ({ request, url: new URL(request.url) }) as never
const adRow = { id, kind: 'direct', status: 'paused', slots: ['home_top'], audience: 'all', priority: 0, impressions: 0, clicks: 0, advertiser_name: '한빛연기학원' }
const goodAd = { kind: 'direct', slots: ['home_top'], advertiser_name: '한빛연기학원', link_url: 'https://example.com', image_banner: KEY }
const body = (call: ReturnType<typeof fakeApi>['call']) => JSON.parse(String(call().init.body))
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('추가하고 고치기', () => {
  it('누구 광고인지부터 순서대로 첫 안내만 돌려주고 서버로 보내지 않는다', async () => {
    const { api } = fakeApi(adRow)
    const bad = { priority: -1, share_percent: '1.5', start_date: '2026-11-02', end_date: '2026-11-01', image_banner: 'x' }
    for (const [sent, error] of [
      [{ ...bad, kind: 'x' }, '누구 광고인지 골라 주세요.'],
      [{ ...bad, kind: 'direct' }, '순서는 0부터 1,000까지 정할 수 있어요.'],
      [{ ...bad, kind: 'direct', priority: 0 }, '비율은 0%부터 100%까지 정할 수 있어요.'],
      [{ ...bad, kind: 'house', priority: 0, share_percent: 0, end_date: '2026-02-30' }, '날짜를 다시 골라 주세요.'],
      [{ ...bad, kind: 'house', priority: 0, share_percent: 0 }, '끝나는 날이 시작하는 날보다 앞이에요.'],
      [{ kind: 'direct', image_banner: 'x' }, '그림을 다시 올려 주세요.'],
      [{ kind: 'direct' }, '광고주 이름을 적어 주세요.'],
      [{ ...goodAd, link_url: 'ftp://x' }, '누르면 열리는 주소는 https:// 로 시작해요.'],
      [{ kind: 'house' }, '앱 화면 주소는 / 로 시작해요. 예: /pro'],
      [{ kind: 'house', where: 'other', app_path: 'pro' }, '앱 화면 주소는 / 로 시작해요. 예: /pro'],
      [{ kind: 'house', where: '/pro' }, '그림을 올리거나 보일 글을 적어 주세요.'],
      [{ ...goodAd, slots: [], status: 'active' }, '들어갈 화면을 하나는 골라 주세요.'],
    ] as const) expect(await press(POST, sent), error).toEqual([422, { error }])
    expect(api).not.toHaveBeenCalled()
  })
  it('같은 날의 시작과 끝, 겹친 화면과 빈 값을 정리한 본문만 보낸다', async () => {
    const { call } = fakeApi(adRow)
    const sent = { ...goodAd, slots: ['home_top', 1, 'home_top'], priority: '3', share_percent: null, app_path: '/pro', audience: 'free', status: 'paused', start_date: ' 2026-11-01 ', end_date: '2026-11-01', extra: 'x' }
    expect(await press(POST, sent)).toEqual([200, { done: '꺼 둔 채 저장했어요', go: '/ops/app-ads?tab=paused' }])
    expect([call().url.pathname, call().init.method]).toEqual(['/v2/admin/ads', 'POST'])
    expect(body(call)).toEqual({
      ...goodAd, priority: 3, share_percent: 100, app_path: null, audience: 'all', status: 'paused',
      headline: null, body: null, starts_at: '2026-10-31T15:00:00.000Z', ends_at: '2026-11-01T15:00:00.000Z', image_large_banner: null, image_medium_rectangle: null,
    })
  })
  it('우리 앱 광고는 고른 앱 화면을 보내고, 켜면 켜진 것으로 간다', async () => {
    const { call } = fakeApi({ ...adRow, status: 'active' })
    expect((await press(POST, { kind: 'house', where: '/challenges', app_path: '/old', headline: '이번 주 대사', audience: 'free', slots: ['home_top'], status: 'active' }))[1]).toEqual({ done: '광고를 켰어요', go: '/ops/app-ads' })
    expect(body(call)).toMatchObject({ kind: 'house', app_path: '/challenges', audience: 'free', link_url: null, share_percent: 50 })
    const other = fakeApi(adRow)
    await press(POST, { kind: 'house', where: 'other', app_path: '/reading/new', headline: '이번 주 대사' })
    expect(body(other.call)).toMatchObject({ app_path: '/reading/new' })
  })
  it('고치면 그 광고에만 보내고 켜짐은 건드리지 않는다. 식별자가 틀리면 보내지 않는다', async () => {
    const { api, call } = fakeApi(adRow)
    expect((await press(POST, { ...goodAd, id: '../x' }))[0]).toBe(400)
    expect(api).not.toHaveBeenCalled()
    expect(await press(POST, { ...goodAd, id })).toEqual([200, { done: '고친 내용을 저장했어요', go: `/ops/app-ads/${id}` }])
    expect([call().url.pathname, call().init.method]).toEqual([`/v2/admin/ads/${id}`, 'PATCH'])
    expect(body(call)).not.toHaveProperty('status')
  })
})

describe('켜고 끄기', () => {
  it('상태 하나만 보내고, 되돌리면 누르기 전으로 보낸다', async () => {
    const { call } = fakeApi(adRow)
    const [status, answer] = await press(POST, { id, was: 'active', status: 'ended' })
    expect([status, answer, call().url.pathname, call().init.method, body(call)]).toEqual([200, { done: '한빛연기학원 광고를 끝냈어요', undo: { id, status: 'active', was: 'ended' }, go: '/ops/app-ads' }, `/v2/admin/ads/${id}`, 'PATCH', { status: 'ended' }])
    const undone = fakeApi(adRow)
    expect((await press(POST, answer.undo))[1].done).toBe('한빛연기학원 광고를 켰어요')
    expect(body(undone.call)).toEqual({ status: 'active' })
  })
  it('스위치를 끄면 칸이 빠진 채 오고, 멈춘다', async () => {
    const { call } = fakeApi(adRow)
    expect((await press(POST, { id, was: 'active' }))[1]).toEqual({ done: '한빛연기학원 광고를 멈췄어요', undo: { id, status: 'active', was: 'paused' } })
    expect(body(call)).toEqual({ status: 'paused' })
  })
  it('모르는 상태, 틀린 식별자, 다른 사이트에서 온 요청은 보내지 않는다', async () => {
    const { api } = fakeApi(adRow)
    for (const sent of [{ id, was: 'active', status: 'gone' }, { id: '../x', was: 'active', status: 'ended' }, { id, status: 'ended' }, { action: 'toString', id }, null, []]) expect((await press(POST, sent))[0]).toBe(400)
    const url = new URL('https://ops.example.com/ops/app-ads.json')
    const foreign = await POST({ url, request: new Request(url, { method: 'POST', headers: { origin: 'https://evil.example' }, body: JSON.stringify({ id, was: 'active', status: 'ended' }) }) } as never) as Response
    expect(foreign.status).toBe(403)
    expect(api).not.toHaveBeenCalled()
  })
  it('운영 API가 죽어도 응답에는 토큰이나 내부 내용을 싣지 않는다', async () => {
    fakeApi(() => { throw new Error('Bearer secret-token leaked') })
    const [status, answer] = await press(POST, goodAd)
    expect(status).toBe(502)
    expect(JSON.stringify(answer)).not.toContain('secret-token')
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
      expect([response.status, await response.json()]).toEqual([422, { error: '그림의 크기를 읽지 못했어요. 다른 파일로 올려 주세요.' }])
    }
    expect(api).not.toHaveBeenCalled()
  })

  it('신고 형식·용량·규격 오류를 구분하고 정확히 2 MiB까지 받는다', async () => {
    const { api } = fakeApi((init: RequestInit) => init.method === 'PUT' ? new Response() : Response.json({ key: KEY, upload_url: 'https://storage.example/put' }))
    const limit = 2 * 1024 * 1024
    const large = new Uint8Array(limit + 1)
    large.set(png(320, 50))
    for (const [body, type, status, error] of [
      [large, 'image/png', 413, '그림은 2MB까지 올릴 수 있어요.'],
      [large, 'image/gif', 415, '그림은 PNG, JPEG, WebP만 올릴 수 있어요.'],
      [new Uint8Array(), 'image/png', 400, '파일이 비어 있어요.'],
      [png(320, 50), 'image/jpeg', 422, '그림의 크기를 읽지 못했어요. 다른 파일로 올려 주세요.'],
      [png(640, 150), 'image/png', 422, '올린 그림은 640×150이에요. 320×50이나 그 2~4배 크기로 올려 주세요.'],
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
    expect([response.status, await response.json()]).toEqual([502, { error: '그림을 저장소에 올리지 못했어요. (403)' }])
  })
})
