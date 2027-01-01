import { describe, expect, it } from 'vitest'
import { isAdsHost, opensHere } from './ads-host'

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

  it('광고 관리 화면과 API, 정적 파일만 연다', () => {
    const opens = (path: string, host = 'ad.acttub.com') => opensHere(new URL(path, `https://${host}`))
    const one = '00112233-4455-6677-8899-aabbccddeeff'
    for (const path of ['/ops/app-ads', '/ops/app-ads/', '/ops/app-ads/new', `/ops/app-ads/${one}`, `/ops/app-ads/${one}/edit`, '/ops/app-ads.json', '/ops/app-ads-image.json', '/favicon.svg', '/_astro/x.js']) expect(opens(path), path).toBe(true)
    // 광고 주소의 모양이 아니면 그 아래라도 열지 않는다.
    for (const path of ['/', '/ops', '/ops/', '/ops/sessions', '/ops/latest.json', '/ops/blog', '/ops/posters.json', '/ops/app-ads/all', `/ops/app-ads/${one}/stats`, '/ops/app-ads/../sessions', '/ops/app-ads-image.json/x']) {
      expect(opens(path), path).toBe(false)
      expect(opens(path, 'ops.acttub.com'), path).toBe(true)
    }
  })
})
