import { describe, expect, it } from 'vitest'
import { ad, buildAdBody as build } from './app-ads'
import { checked } from '../test/checked'

const buildAdBody = checked(build)

const id = '00112233-4455-6677-8899-aabbccddeeff'
describe('우리 앱 광고 노출 비율', () => {
  it('응답에 없거나 범위 밖이면 50으로 본다', () => {
    const share = (share_percent?: unknown) => ad.parse({ id, kind: 'house', status: 'active', slots: [], audience: 'all', priority: 0, share_percent }).share_percent
    expect(share()).toBe(50)
    expect(share(30)).toBe(30)
    expect(share(0)).toBe(0)
    expect(share(101)).toBe(50)
    expect(share(2.5)).toBe(50)
    expect(share(70)).toBe(70)
  })
  it('빈 문자열과 null만 누락과 같고 공백과 숫자 문자열은 숫자로 바꾼다', () => {
    const direct = { kind: 'direct', advertiser_name: '학원', link_url: 'https://example.test' }
    const house = { kind: 'house', app_path: '/pro', image_banner: 'https://example.test/banner', status: 'paused' }
    for (const share_percent of ['', null]) {
      expect(build({ ...direct, share_percent }).share_percent).toBe(100)
      expect(build({ ...house, share_percent })).toMatchObject({ share_percent: 50, status: 'paused', headline: null })
    }
    expect(build({ ...house, share_percent: ' ' }).share_percent).toBe(0)
    expect(build({ ...house, share_percent: '3' }).share_percent).toBe(3)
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
