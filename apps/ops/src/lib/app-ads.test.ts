import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { buildAdBody as build, fitsSize, imageSize, isHttpLink, readAppAds, readLately, readStats } from './app-ads'
import { endOfKstDay, endsAtToDate, startOfKstDay } from './app-ads-view'
import { kstDate } from './days'
import { checked } from '../test/checked'

const buildAdBody = checked(build)

const id = '00112233-4455-6677-8899-aabbccddeeff'
const KEY = 'ads/banner/0b1c2d3e-0000-4000-8000-00000000abcd.png'
const CHANGED = '서버가 준 값의 모양이 달라져 읽지 못했어요.'
const read = (reply: unknown) => {
  fakeApi(reply)
  return readAppAds()
}
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

describe('한국 날짜', () => {
  it('시작일은 그날 00:00, 종료일은 그날 24시(다음날 00:00)까지 포함하고 되돌리면 같은 날짜다', () => {
    expect(startOfKstDay('2026-11-01')).toBe('2026-10-31T15:00:00.000Z')
    expect(endOfKstDay('2026-11-30')).toBe('2026-11-30T15:00:00.000Z')
    expect(kstDate(startOfKstDay('2026-11-01'))).toBe('2026-11-01')
    expect(endsAtToDate(endOfKstDay('2026-11-30'))).toBe('2026-11-30')
    expect(kstDate('2026-10-31T15:30:00Z')).toBe('2026-11-01')
  })
})

describe('광고 입력 검사', () => {
  const direct = { kind: 'direct', slots: ['home_top'], advertiser_name: '한빛연기학원', link_url: 'https://example.com', image_banner: KEY }
  it('직접 광고는 광고주와 http(s) 링크가 있어야 한다', () => {
    const ok = buildAdBody({ ...direct, start_date: '2026-11-01', end_date: '2026-11-30', priority: 3 })
    expect(ok.ok && ok.body).toMatchObject({ kind: 'direct', link_url: 'https://example.com', app_path: null, priority: 3,
      starts_at: '2026-10-31T15:00:00.000Z', ends_at: '2026-11-30T15:00:00.000Z', image_banner: KEY })
    expect(buildAdBody({ ...direct, link_url: 'ftp://x' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, link_url: 'javascript:alert(1)' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, advertiser_name: ' ' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, image_banner: 'file:///etc/passwd' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, start_date: '2026-11-30', end_date: '2026-11-01' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, priority: 1001 })).toMatchObject({ ok: false })
  })
  it('우리 앱 광고는 / 로 시작하는 경로와 이미지나 제목이 있어야 한다', () => {
    const ok = buildAdBody({ kind: 'house', slots: ['home_top'], audience: 'free', app_path: '/pro', headline: 'Pro 를 써 보세요', link_url: 'https://ignored' })
    expect(ok.ok && ok.body).toMatchObject({ kind: 'house', audience: 'free', app_path: '/pro', link_url: null })
    expect(buildAdBody({ kind: 'house', app_path: 'pro', headline: 'x' })).toMatchObject({ ok: false })
    expect(buildAdBody({ kind: 'house', app_path: '/pro' })).toMatchObject({ ok: false })
  })
  it('http 링크 판정', () => {
    expect(isHttpLink('https://a.co/x?y=1')).toBe(true)
    for (const bad of [null, '', 'a.com', 'https://', 'https://a b']) expect(isHttpLink(bad)).toBe(false)
  })
})

describe('이미지 크기', () => {
  it('PNG 머리에서 크기를 읽는다', () => {
    const png = new Uint8Array(33)
    png.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0)
    png.set([0x49, 0x48, 0x44, 0x52], 12)
    new DataView(png.buffer).setUint32(16, 320)
    new DataView(png.buffer).setUint32(20, 50)
    expect(imageSize(png, 'image/png')).toEqual({ width: 320, height: 50 })
    expect(imageSize(png.subarray(0, 19), 'image/png')).toBeNull()
    expect(imageSize(png, 'image/jpeg')).toBeNull()
    expect(imageSize(Buffer.from('GIF89a@\x012\x00', 'latin1'), 'image/png')).toBeNull()
    png[4] = 0
    expect(imageSize(png, 'image/png')).toBeNull()
  })
  it('기준·점진 JPEG에서 크기를 읽는다', () => {
    for (const marker of [0xc0, 0xc2]) {
      const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 4, 0, 0, 0xff, marker, 0, 11, 8, 0, 100, 1, 64, 3, 0, 0, 0])
      expect(imageSize(jpeg, 'image/jpeg')).toEqual({ width: 320, height: 100 })
    }
  })
  it('EXIF 방향이 6이어도 저장된 가로·세로를 쓴다', () => {
    const rotated = Buffer.from('ffd8ffe100224578696600004d4d002a00000008000101120003000000010006000000000000ffc0000b080032014003000000', 'hex')
    expect(imageSize(rotated, 'image/jpeg')).toEqual({ width: 320, height: 50 })
  })
  it('WebP VP8과 VP8L의 크기를 읽는다', () => {
    const vp8 = Buffer.from('524946461600000057454250565038200a0000001000009d012a40013200', 'hex')
    const vp8l = Buffer.from('5249464612000000574542505650384c050000002f3f410c0000', 'hex')
    for (const webp of [vp8, vp8l]) expect(imageSize(webp, 'image/webp')).toEqual({ width: 320, height: 50 })
  })
  it('WebP VP8X 에서 크기를 읽는다', () => {
    const webp = new Uint8Array(30)
    webp.set([0x52, 0x49, 0x46, 0x46], 0)
    webp.set([0x57, 0x45, 0x42, 0x50], 8)
    webp.set([0x56, 0x50, 0x38, 0x58], 12)
    webp.set([0x2b, 0x01, 0x00], 24) // 가로 300 - 1
    webp.set([0xf9, 0x00, 0x00], 27) // 세로 250 - 1
    expect(imageSize(webp, 'image/webp')).toEqual({ width: 300, height: 250 })
    webp[20] = 1
    expect(imageSize(webp, 'image/webp')).toBeNull()
  })
  it('규격 또는 2~4배만 맞는다', () => {
    expect(fitsSize('BANNER', 320, 50)).toBe(true)
    expect(fitsSize('BANNER', 640, 100)).toBe(true)
    expect(fitsSize('BANNER', 960, 150)).toBe(true)
    expect(fitsSize('BANNER', 1280, 200)).toBe(true)
    expect(fitsSize('BANNER', 640, 150)).toBe(false)
    expect(fitsSize('BANNER', 1600, 250)).toBe(false)
    expect(fitsSize('BANNER', 300, 250)).toBe(false)
    expect(fitsSize('MEDIUM_RECTANGLE', 600, 500)).toBe(true)
  })
})

describe('운영 API 응답 읽기·호출', () => {
  const row = { id, kind: 'direct', status: 'active', slots: ['home_top'], audience: 'all', priority: 1, impressions: 3, clicks: 1 }
  const period = { from: '2026-10-01', to: '2026-10-02' }
  it('목록과 통계를 검증해 읽는다', async () => {
    expect((await read({ ads: [row], slots: [] })).ads[0]).toMatchObject({ id, kind: 'direct', impressions: 3, clicks: 1, link_url: null })
    await expect(read({ ads: [{ ...row, status: 'x' }], slots: [] })).rejects.toThrow(CHANGED)
    await expect(read({})).rejects.toThrow(CHANGED)
    fakeApi({ ...period, days: [{ day: '2026-10-01', impressions: 1, clicks: 0 }, { day: '2026-10-02', impressions: 0, clicks: 0 }], impressions: 1, clicks: 0 })
    expect(await readStats(id, period)).toMatchObject({ days: [{ day: '2026-10-01' }, { day: '2026-10-02' }], impressions: 1 })
    fakeApi({ from: 'bad', to: '2026-10-02', days: [] })
    await expect(readStats(id, period)).rejects.toThrow(CHANGED)
  })
  it('토큰이 없으면 호출하지 않고, 있으면 Bearer 로만 보낸다', async () => {
    const { api } = fakeApi({}, { token: '' })
    await expect(readAppAds()).rejects.toThrow('서버 열쇠')
    expect(api).not.toHaveBeenCalled()
    const { call } = fakeApi({ ...period, days: [] }, { token: 'secret-token' })
    await readStats('x', period)
    expect(String(call().url)).toBe('https://acttub.com/v2/admin/ads/x/stats?from=2026-10-01&to=2026-10-02')
    expect(call().headers.get('Authorization')).toBe('Bearer secret-token')
  })
  it('운영 API 오류는 비밀 없이 읽기 쉬운 문구로 바꾼다', async () => {
    fakeApi({ detail: [{ loc: ['body', 'link_url'], msg: 'Value error, link_url must be an http or https address' }] }, { status: 422 })
    await expect(readAppAds()).rejects.toThrow('link_url')
    fakeApi({ detail: 'Not Found' }, { status: 404 })
    await expect(readAppAds()).rejects.toThrow('아직 운영 서버에 없어요')
  })
  it('어제와 그저께 수를 광고마다 읽는다. 못 읽은 광고가 있으면 합계는 비운다', async () => {
    const other = id.replace('0', '9')
    const { ads } = await read({ ads: [row, { ...row, id: other }], slots: [] })
    const days = [{ day: '2026-10-27', impressions: 2, clicks: 0 }, { day: '2026-10-28', impressions: 3, clicks: 1 }]
    const { api } = fakeApi({ from: '2026-10-27', to: '2026-10-28', days, impressions: 5, clicks: 1 })
    const both = { day: { impressions: 3, clicks: 1 }, before: { impressions: 2, clicks: 0 } }
    const good = await readLately(ads, '2026-10-28')
    expect([good.each.get(id), good.all]).toEqual([both, { day: { impressions: 6, clicks: 2 }, before: { impressions: 4, clicks: 0 } }])
    expect(String(api.mock.calls[0][0])).toContain('/stats?from=2026-10-27&to=2026-10-28')
    const replies = [{}, { from: '2026-10-27', to: '2026-10-28', days, impressions: 5, clicks: 1 }]
    fakeApi(() => Response.json(replies.pop()))
    const half = await readLately(ads, '2026-10-28')
    expect([half.each.get(id), half.each.get(other), half.all]).toEqual([both, null, null])
    expect((await readLately([], '2026-10-28')).all).toEqual({ day: { impressions: 0, clicks: 0 }, before: { impressions: 0, clicks: 0 } })
  })
})

describe('칸별 지금 뜨는 광고', () => {
  const ad = { id, kind: 'direct', status: 'active', slots: ['home_top'], audience: 'all', priority: 1 }
  const slot = {
    key: 'home_top', size: 'BANNER', width: 320, height: 50, phase: 'BROWSE', full_screen: false,
    showing: [{ kind: 'DIRECT', ad_id: id, percent: 20 }, { kind: 'NETWORK', ad_id: null, percent: 80 }],
  }

  it('서버가 준 칸과 몫을 그대로 쓰고 광고를 이어 붙인다', async () => {
    const { slots } = await read({ ads: [ad], slots: [slot] })
    expect(slots[0]).toMatchObject({ label: '홈 위', fullScreen: false, showing: [{ kind: 'DIRECT', ad: { id }, percent: 20 }, { kind: 'NETWORK', ad: null, percent: 80 }] })
  })

  it('이름을 모르는 새 칸은 키로 보여 준다', async () => {
    expect((await read({ ads: [], slots: [{ ...slot, key: 'new_top', showing: [] }] })).slots[0].label).toBe('new_top')
  })

  it('모르는 규격·종류나 slots 없는 응답은 읽지 않는다', async () => {
    for (const bad of [{ size: 'WIDE' }, { showing: [{ kind: 'VIDEO', ad_id: null, percent: 1 }] }]) {
      await expect(read({ ads: [ad], slots: [{ ...slot, ...bad }] })).rejects.toThrow(CHANGED)
    }
    await expect(read({ ads: [ad] })).rejects.toThrow(CHANGED)
  })
})
