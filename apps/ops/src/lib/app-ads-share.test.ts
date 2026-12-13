import { describe, expect, it } from 'vitest'
import { DEFAULT_SHARE_PERCENT, buildAdBody, houseShare, parseAd, parseShare, shareLabel, showingFor, type AppAd } from './app-ads'

const id = '00112233-4455-6677-8899-aabbccddeeff'
const house = (over: Partial<AppAd> = {}): AppAd => ({
  id, kind: 'house', status: 'active', slots: ['home_top'], audience: 'all', priority: 0, share_percent: 50,
  advertiser_name: null, headline: 'Pro 를 써 보세요', body: null,
  image_large_banner: null, image_banner: null, image_medium_rectangle: null,
  image_large_banner_url: null, image_banner_url: null, image_medium_rectangle_url: null,
  link_url: null, app_path: '/pro', starts_at: null, ends_at: null, created_at: '', updated_at: '', impressions: 0, clicks: 0, ...over,
})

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
  it('카드 문구: 100% 면 비율을 적지 않는다', () => {
    expect(shareLabel(50)).toBe('Pro 홍보 50% · AdMob 50%')
    expect(shareLabel(0)).toBe('Pro 홍보 0% · AdMob 100%')
    expect(shareLabel(100)).toBe('')
  })
  it('house 가 뽑히면 비율을 같이 돌려주고, 번갈아 뜨면 평균', () => {
    expect(showingFor('home_top', [house({ share_percent: 30 })], 'free')).toMatchObject({ kind: 'house', share: 30 })
    expect(houseShare([house({ share_percent: 20 }), house({ share_percent: 61 })])).toBe(41)
    expect(showingFor('home_top', [], 'free').share).toBeUndefined()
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
  it('직접 광고가 100% 미만이면 직접 → 우리 앱 → AdMob 순서로 쌓아 보여준다', () => {
    const acti = house({ kind: 'direct', advertiser_name: 'ACTI', share_percent: 20, link_url: 'https://acti.acttub.com', image_banner: 'https://x/b.png' })
    const pro = house({ advertiser_name: 'Pro 홍보', share_percent: 30 })
    expect(showingFor('home_top', [acti, pro], 'free')).toMatchObject({ kind: 'direct', mix: 'ACTI 20% · Pro 홍보 30% · AdMob 50%' })
    expect(showingFor('home_top', [acti], 'free').mix).toBe('ACTI 20% · AdMob 80%')
    expect(showingFor('home_top', [{ ...acti, share_percent: 100 }, pro], 'free').mix).toBeUndefined()
  })
})
