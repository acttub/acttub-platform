import { describe, expect, it, vi } from 'vitest'
import { applySiteRules } from './site-rules'

const page = (init: ResponseInit = {}) => vi.fn(async () => new Response('<p>화면</p>', { status: 200, ...init }))
const securityHeaders = {
  'x-content-type-options': 'nosniff',
  'referrer-policy': 'strict-origin-when-cross-origin',
  'x-frame-options': 'SAMEORIGIN',
  'x-robots-tag': 'noindex, nofollow',
  'content-security-policy': expect.stringContaining("script-src 'self';"),
}
const headersOf = (response: Response) =>
  Object.fromEntries(Object.keys(securityHeaders).map((name) => [name, response.headers.get(name)]))

describe('vercel.json 에서 옮긴 리다이렉트', () => {
  it('ads.acttub.com 은 경로·쿼리를 그대로 ad.acttub.com 으로 307 한다', async () => {
    const render = page()
    const response = await applySiteRules(new URL('https://ads.acttub.com/ops/app-ads?x=1'), render)
    expect(response.status).toBe(307)
    expect(response.headers.get('location')).toBe('https://ad.acttub.com/ops/app-ads?x=1')
    expect(render).not.toHaveBeenCalled()
  })

  it('ads.acttub.com 의 / 도 ad.acttub.com 으로 먼저 넘긴다', async () => {
    const response = await applySiteRules(new URL('https://ads.acttub.com/'), page())
    expect(response.headers.get('location')).toBe('https://ad.acttub.com/')
  })

  it('ad.acttub.com 의 / 는 광고 관리로, 다른 주소의 / 는 /ops 로 307 한다', async () => {
    const ad = await applySiteRules(new URL('https://ad.acttub.com/'), page())
    expect([ad.status, ad.headers.get('location')]).toEqual([307, '/ops/app-ads'])
    const ops = await applySiteRules(new URL('http://localhost:4321/'), page())
    expect([ops.status, ops.headers.get('location')]).toEqual([307, '/ops'])
  })

  it('/ 에서 넘길 때 쿼리를 그대로 붙인다', async () => {
    const ad = await applySiteRules(new URL('https://ad.acttub.com/?x=1'), page())
    expect(ad.headers.get('location')).toBe('/ops/app-ads?x=1')
    const ops = await applySiteRules(new URL('https://ops.acttub.com/?x=1&y=2'), page())
    expect(ops.headers.get('location')).toBe('/ops?x=1&y=2')
  })

  it('옛 화면의 주소는 새 자리로 307 한다', async () => {
    for (const [from, to] of [['/ops/users', '/ops/use'], ['/ops/ads/', '/ops/acquisition?tab=ads'], ['/ops/advisors', '/ops/sessions?who=advisor'], ['/ops/langfuse/a1', '/ops/sessions/a1']]) {
      const render = page()
      const response = await applySiteRules(new URL(from, 'https://ops.acttub.com'), render)
      expect([response.status, response.headers.get('location')]).toEqual([307, to])
      expect(render).not.toHaveBeenCalled()
    }
  })

  it('리다이렉트 응답에도 보안 헤더를 단다', async () => {
    const response = await applySiteRules(new URL('https://ops.acttub.com/'), page())
    expect(headersOf(response)).toEqual(securityHeaders)
  })

  it('/ 가 아닌 경로는 화면을 그대로 그린다', async () => {
    const render = page()
    const response = await applySiteRules(new URL('https://ad.acttub.com/ops/app-ads'), render)
    expect(render).toHaveBeenCalledOnce()
    expect(response.status).toBe(200)
    expect(await response.text()).toBe('<p>화면</p>')
  })
})

describe('빌드가 넣은 호스트의 리다이렉트', () => {
  const dev = { site: 'dev-ops.example.test', ads: ['dev-ad.example.test', 'dev-ads.example.test'] }

  it('정본이 아닌 광고 주소는 정본 광고 주소로 넘긴다', async () => {
    const response = await applySiteRules(new URL('https://dev-ads.example.test/ops/app-ads?x=1'), page(), dev)
    expect([response.status, response.headers.get('location')]).toEqual([307, 'https://dev-ad.example.test/ops/app-ads?x=1'])
  })

  it('정본 광고 주소의 / 는 광고 관리로, ops 주소의 / 는 /ops 로 넘긴다', async () => {
    const ad = await applySiteRules(new URL('https://dev-ad.example.test/'), page(), dev)
    expect([ad.status, ad.headers.get('location')]).toEqual([307, '/ops/app-ads'])
    const ops = await applySiteRules(new URL('https://dev-ops.example.test/'), page(), dev)
    expect([ops.status, ops.headers.get('location')]).toEqual([307, '/ops'])
  })

  it('목록에 없는 운영 광고 주소는 넘기지 않는다', async () => {
    const render = page()
    const response = await applySiteRules(new URL('https://ads.acttub.com/ops/app-ads'), render, dev)
    expect(response.status).toBe(200)
    expect(render).toHaveBeenCalledOnce()
  })
})

describe('vercel.json 에서 옮긴 보안 헤더', () => {
  it('화면 응답에 네 헤더를 단다', async () => {
    const response = await applySiteRules(new URL('https://ops.acttub.com/ops'), page())
    expect(headersOf(response)).toEqual(securityHeaders)
  })

  it('화면이 이미 단 헤더는 덮지 않는다', async () => {
    const response = await applySiteRules(
      new URL('https://ops.acttub.com/ops/sessions'),
      page({ headers: { 'Referrer-Policy': 'no-referrer' } }),
    )
    expect(response.headers.get('referrer-policy')).toBe('no-referrer')
    expect(response.headers.get('x-frame-options')).toBe('SAMEORIGIN')
  })

  it('헤더가 잠긴 응답도 던지지 않고 상태·위치를 지킨 채 헤더를 단다', async () => {
    const locked = Response.redirect('https://ops.acttub.com/ops', 302)
    const response = await applySiteRules(new URL('https://ops.acttub.com/ops/x'), async () => locked)
    expect(response.status).toBe(302)
    expect(response.headers.get('location')).toBe('https://ops.acttub.com/ops')
    expect(headersOf(response)).toEqual(securityHeaders)
  })
})
