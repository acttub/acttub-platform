import { describe, expect, it } from 'vitest'
import { DEFAULT_SHARE_PERCENT, buildAdBody, parseAd, parseShare } from './app-ads'

const id = '00112233-4455-6677-8899-aabbccddeeff'
describe('우리 앱 광고 노출 비율', () => {
  it('응답에 없거나 범위 밖이면 50으로 본다', () => {
    expect(parseShare(undefined)).toBe(DEFAULT_SHARE_PERCENT)
    expect(parseShare(30)).toBe(30)
    expect(parseShare(0)).toBe(0)
    expect(parseShare(101)).toBe(50)
    expect(parseShare(2.5)).toBe(50)
    const raw = { id, kind: 'house', status: 'active', slots: [], audience: 'all', priority: 0 }
    expect(parseAd(raw)?.share_percent).toBe(50)
    expect(parseAd({ ...raw, share_percent: 70 })?.share_percent).toBe(70)
  })
  it('입력 검사: 0~100 정수, 비우면 house 50 · direct 100', () => {
    const base = { kind: 'house', slots: ['home_top'], app_path: '/pro', headline: '문구' }
    expect(buildAdBody({ ...base, share_percent: 100 })).toMatchObject({ ok: true, body: { share_percent: 100 } })
    expect(buildAdBody({ ...base, share_percent: 0 })).toMatchObject({ ok: true, body: { share_percent: 0 } })
    expect(buildAdBody(base)).toMatchObject({ ok: true, body: { share_percent: 50 } })
    expect(buildAdBody({ ...base, share_percent: '' })).toMatchObject({ ok: true, body: { share_percent: 50 } })
    expect(buildAdBody({ ...base, share_percent: 101 })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...base, share_percent: -1 })).toMatchObject({ ok: false })
    expect(buildAdBody({ ...base, share_percent: 1.5 })).toMatchObject({ ok: false })
    const direct = { kind: 'direct', slots: [], advertiser_name: '학원', link_url: 'https://x.kr' }
    expect(buildAdBody({ ...direct, share_percent: 999 })).toMatchObject({ ok: false })
    expect(buildAdBody(direct)).toMatchObject({ ok: true, body: { share_percent: 100 } })
    expect(buildAdBody({ ...direct, share_percent: 20 })).toMatchObject({ ok: true, body: { share_percent: 20 } })
  })
})
