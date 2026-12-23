import { describe, expect, it } from 'vitest'
import { adsRoute, isAdsHost } from './ads-host'

describe('ads.acttub.com 경로 나누기', () => {
  it('광고 관리 주소만 알아본다', () => {
    expect(isAdsHost(new URL('https://ad.acttub.com/ops/app-ads'))).toBe(true)
    expect(isAdsHost(new URL('https://ads.acttub.com/ops/app-ads'))).toBe(true)
    expect(isAdsHost(new URL('https://ops.acttub.com/ops/app-ads'))).toBe(false)
  })

  it('빌드가 넣은 광고 관리 주소를 따른다', () => {
    const dev = { site: 'dev-ops.example.test', ads: ['dev-ad.example.test'] }
    expect(isAdsHost(new URL('https://dev-ad.example.test/ops/app-ads'), dev)).toBe(true)
    expect(isAdsHost(new URL('https://ad.acttub.com/ops/app-ads'), dev)).toBe(false)
    expect(isAdsHost(new URL('https://dev-ops.example.test/ops/app-ads'), dev)).toBe(false)
  })

  it('광고 관리 화면과 API, 정적 파일은 그대로 연다', () => {
    expect(adsRoute('/ops/app-ads', true)).toEqual({ kind: 'pass' })
    expect(adsRoute('/ops/app-ads.json', true)).toEqual({ kind: 'pass' })
    expect(adsRoute('/ops/app-ads-image.json', false)).toEqual({ kind: 'pass' })
    expect(adsRoute('/styles.css', false)).toEqual({ kind: 'pass' })
    expect(adsRoute('/_astro/x.js', false)).toEqual({ kind: 'pass' })
  })

  it('다른 운영 화면과 데이터는 광고 관리로 돌려보낸다', () => {
    expect(adsRoute('/ops/sessions', true)).toEqual({ kind: 'redirect', location: '/ops/app-ads' })
    expect(adsRoute('/ops/latest.json', true)).toEqual({ kind: 'redirect', location: '/ops/app-ads' })
    expect(adsRoute('/', true)).toEqual({ kind: 'redirect', location: '/ops/app-ads' })
  })

  it('/ops 는 로그인 전엔 로그인 화면, 로그인 뒤엔 광고 관리', () => {
    expect(adsRoute('/ops', false)).toEqual({ kind: 'login' })
    expect(adsRoute('/ops/', true)).toEqual({ kind: 'redirect', location: '/ops/app-ads' })
  })
})
