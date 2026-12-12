import { describe, expect, it, vi } from 'vitest'
import {
  showingFor,
  adminCall, buildAdBody, endOfKstDay, endsAtToDate, fitsSize, imageSize, isHttpLink, kstDate, parseAdList, parseStats, periodLabel,
  startOfKstDay, startsAtToDate, clickRate,
} from './app-ads'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const KEY = 'ads/banner/0b1c2d3e-0000-4000-8000-00000000abcd.png'

describe('한국 날짜', () => {
  it('시작일은 그날 00:00, 종료일은 그날 24시(다음날 00:00)까지 포함하고 되돌리면 같은 날짜다', () => {
    expect(startOfKstDay('2026-11-01')).toBe('2026-10-31T15:00:00.000Z')
    expect(endOfKstDay('2026-11-30')).toBe('2026-11-30T15:00:00.000Z')
    expect(startsAtToDate(startOfKstDay('2026-11-01'))).toBe('2026-11-01')
    expect(endsAtToDate(endOfKstDay('2026-11-30'))).toBe('2026-11-30')
    expect(kstDate('2026-10-31T15:30:00Z')).toBe('2026-11-01')
    expect(periodLabel({ starts_at: null, ends_at: null })).toBe('기간 제한 없음')
    expect(periodLabel({ starts_at: startOfKstDay('2026-11-01'), ends_at: null })).toBe('2026-11-01 ~ 제한 없음')
  })
})

describe('광고 입력 검사', () => {
  const direct = { kind: 'direct', slots: ['home_top'], advertiser_name: '한빛연기학원', link_url: 'https://example.com', image_banner: KEY }
  it('직접 광고는 광고주·http(s) 링크·칸 규격 이미지가 있어야 한다', () => {
    const ok = buildAdBody({ ...direct, start_date: '2026-11-01', end_date: '2026-11-30', priority: 3 })
    expect(ok.ok && ok.body).toMatchObject({ kind: 'direct', link_url: 'https://example.com', app_path: null, priority: 3,
      starts_at: '2026-10-31T15:00:00.000Z', ends_at: '2026-11-30T15:00:00.000Z', image_banner: KEY })
    expect(buildAdBody({ ...direct, link_url: 'ftp://x' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, link_url: 'javascript:alert(1)' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, advertiser_name: ' ' })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...direct, image_banner: '' })).toMatchObject({ ok: false, error: expect.stringContaining('320×50') })
    expect(buildAdBody({ ...direct, slots: ['nope'] })).toMatchObject({ ok: false })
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
    expect(imageSize(new Uint8Array(10), 'image/png')).toBeNull()
  })
  it('JPEG SOF 에서 크기를 읽는다', () => {
    const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x04, 0, 0, 0xff, 0xc0, 0x00, 0x0b, 8, 0x00, 0x64, 0x01, 0x40, 3, 0, 0, 0])
    expect(imageSize(jpeg, 'image/jpeg')).toEqual({ width: 320, height: 100 })
  })
  it('WebP VP8X 에서 크기를 읽는다', () => {
    const webp = new Uint8Array(30)
    webp.set([0x52, 0x49, 0x46, 0x46], 0)
    webp.set([0x57, 0x45, 0x42, 0x50], 8)
    webp.set([0x56, 0x50, 0x38, 0x58], 12)
    webp.set([0x2b, 0x01, 0x00], 24) // 가로 300 - 1
    webp.set([0xf9, 0x00, 0x00], 27) // 세로 250 - 1
    expect(imageSize(webp, 'image/webp')).toEqual({ width: 300, height: 250 })
  })
  it('규격 또는 2~4배만 맞는다', () => {
    expect(fitsSize('BANNER', 320, 50)).toBe(true)
    expect(fitsSize('BANNER', 640, 100)).toBe(true)
    expect(fitsSize('BANNER', 960, 150)).toBe(true)
    expect(fitsSize('BANNER', 1600, 250)).toBe(false)
    expect(fitsSize('BANNER', 300, 250)).toBe(false)
    expect(fitsSize('MEDIUM_RECTANGLE', 600, 500)).toBe(true)
  })
})

describe('운영 API 응답 읽기·호출', () => {
  const row = { id, kind: 'direct', status: 'active', slots: ['home_top'], audience: 'all', priority: 1, impressions: 3, clicks: 1 }
  it('목록과 통계를 검증해 읽는다', () => {
    expect(parseAdList({ ads: [row] })?.[0]).toMatchObject({ id, kind: 'direct', impressions: 3, clicks: 1, link_url: null })
    expect(parseAdList({ ads: [{ ...row, status: 'x' }] })).toBeNull()
    expect(parseAdList({})).toBeNull()
    expect(parseStats({ from: '2026-10-01', to: '2026-10-02', days: [{ day: '2026-10-01', impressions: 1, clicks: 0 }, { day: '2026-10-02', impressions: 0, clicks: 0 }], impressions: 1, clicks: 0 }))
      .toMatchObject({ days: [{ day: '2026-10-01' }, { day: '2026-10-02' }], impressions: 1 })
    expect(parseStats({ from: 'bad', to: '2026-10-02', days: [] })).toBeNull()
    expect(clickRate(0, 0)).toBeNull()
    expect(clickRate(200, 3)).toBe('1.5%')
  })
  it('토큰이 없으면 호출하지 않고, 있으면 Bearer 로만 보낸다', async () => {
    const request = vi.fn(async () => Response.json({ ads: [] }))
    await expect(adminCall('/ads', {}, request as unknown as typeof fetch, '')).rejects.toThrow('인증 설정')
    expect(request).not.toHaveBeenCalled()
    await adminCall('/ads/x/stats', { query: { from: '2026-10-01' } }, request as unknown as typeof fetch, 'secret-token')
    const [url, init] = request.mock.calls[0] as unknown as [URL, RequestInit]
    expect(String(url)).toBe('https://acttub.com/v2/admin/ads/x/stats?from=2026-10-01')
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer secret-token')
  })
  it('운영 API 오류는 비밀 없이 읽기 쉬운 문구로 바꾼다', async () => {
    const unprocessable = async () => Response.json({ detail: [{ loc: ['body', 'link_url'], msg: 'Value error, link_url must be an http or https address' }] }, { status: 422 })
    await expect(adminCall('/ads', { method: 'POST', body: {} }, unprocessable as unknown as typeof fetch, 't')).rejects.toThrow('link_url')
    const missing = async () => Response.json({ detail: 'Not Found' }, { status: 404 })
    await expect(adminCall('/ads', {}, missing as unknown as typeof fetch, 't')).rejects.toThrow('배포 전')
  })
})

describe('칸별 지금 뜨는 광고', () => {
  const base = {
    status: 'active', audience: 'all', priority: 0, advertiser_name: null, headline: null, body: null,
    image_large_banner: null, image_banner: null, image_medium_rectangle: null,
    image_large_banner_url: null, image_banner_url: null, image_medium_rectangle_url: null,
    link_url: null, app_path: null, starts_at: null, ends_at: null, created_at: '', updated_at: '', impressions: 0, clicks: 0,
  } as const
  const academy = { ...base, id: 'a', kind: 'direct', slots: ['auditions_top'], advertiser_name: '학원', link_url: 'https://x.kr', image_large_banner: 'ads/x.png' } as any
  const pro = { ...base, id: 'p', kind: 'house', slots: ['auditions_top', 'home_top'], audience: 'free', app_path: '/pro', image_large_banner: 'ads/p.png' } as any

  it('직접 광고가 있으면 무료·Pro 모두 직접 광고', () => {
    expect(showingFor('auditions_top', [academy, pro], 'free')).toMatchObject({ kind: 'direct', ads: [academy] })
    expect(showingFor('auditions_top', [academy, pro], 'pro')).toMatchObject({ kind: 'direct' })
  })

  it('무료 대상 우리 앱 광고는 Pro 에게 안 뜨고 AdMob', () => {
    expect(showingFor('auditions_top', [pro], 'free').kind).toBe('house')
    expect(showingFor('auditions_top', [pro], 'pro').kind).toBe('admob')
  })

  it('칸 규격 이미지가 없으면 직접 광고는 빠진다', () => {
    const noImage = { ...academy, slots: ['home_top'] }
    expect(showingFor('home_top', [noImage], 'free').kind).toBe('admob')
  })

  it('멈춘 광고와 기간 밖 광고는 빠진다', () => {
    const paused = { ...academy, status: 'paused' }
    const later = { ...academy, starts_at: '2999-01-01T00:00:00+09:00' }
    expect(showingFor('auditions_top', [paused, later], 'free').kind).toBe('admob')
  })

  it('연습 중 칸은 Pro 에게 아무것도 안 뜬다', () => {
    expect(showingFor('upload_wait', [], 'pro').kind).toBe('none')
  })
})
