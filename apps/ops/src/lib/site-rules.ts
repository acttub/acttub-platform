import { ADS_HOME } from './ads-host'

// @astrojs/node 는 public/ 정적 파일을 미들웨어보다 먼저 내보내므로 거기엔 이 헤더가 붙지 않는다.
const SECURITY_HEADERS: [string, string][] = [
  ['X-Content-Type-Options', 'nosniff'],
  ['Referrer-Policy', 'strict-origin-when-cross-origin'],
  ['X-Frame-Options', 'SAMEORIGIN'],
  ['X-Robots-Tag', 'noindex, nofollow'],
]

function redirectLocation(url: URL): string | null {
  // 광고 차단기가 `ads.` 주소를 막는다(ads-host.ts).
  if (url.hostname === 'ads.acttub.com') return `https://ad.acttub.com${url.pathname}${url.search}`
  if (url.pathname !== '/') return null
  return `${url.hostname === 'ad.acttub.com' ? ADS_HOME : '/ops'}${url.search}`
}

function withSecurityHeaders(response: Response): Response {
  const missing = SECURITY_HEADERS.filter(([name]) => !response.headers.has(name))
  if (!missing.length) return response
  try {
    for (const [name, value] of missing) response.headers.set(name, value)
    return response
  } catch {
    // Response.redirect() 가 만든 응답은 헤더가 immutable 이라 set 이 TypeError 를 던진다.
    const headers = new Headers(response.headers)
    for (const [name, value] of missing) headers.set(name, value)
    return new Response(response.body, { status: response.status, statusText: response.statusText, headers })
  }
}

export async function applySiteRules(url: URL, render: () => Promise<Response>): Promise<Response> {
  const location = redirectLocation(url)
  if (location) return withSecurityHeaders(new Response(null, { status: 307, headers: { Location: location } }))
  return withSecurityHeaders(await render())
}
