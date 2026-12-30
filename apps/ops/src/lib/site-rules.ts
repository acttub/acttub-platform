import { ADS_HOME } from './ads-host'
import { OPS_HOSTS, type OpsHosts } from './ops-hosts'

/**
 * 스크립트는 우리 파일만 돌린다. 화면에 끼어든 스크립트는 돌지 않는다. 화면에 직접 적은 스크립트도 막히므로
 * `<script is:inline>` 에 코드를 적지 않는다(scripts/smoke.sh 가 본다). 그림·영상은 저장소의 서명 주소라 https 를 연다.
 */
const CSP = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  "img-src 'self' data: blob: https:",
  "media-src 'self' blob: https:",
  "object-src 'none'",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'self'",
].join('; ')

// @astrojs/node 는 public/ 정적 파일을 미들웨어보다 먼저 내보내므로 거기엔 이 헤더가 붙지 않는다.
const SECURITY_HEADERS: [string, string][] = [
  ['X-Content-Type-Options', 'nosniff'],
  ['Referrer-Policy', 'strict-origin-when-cross-origin'],
  ['X-Frame-Options', 'SAMEORIGIN'],
  ['X-Robots-Tag', 'noindex, nofollow'],
  ['Content-Security-Policy', CSP],
]

function redirectLocation(url: URL, { ads: [adsHost, ...adsAliases] }: OpsHosts): string | null {
  // 광고 차단기가 `ads.` 주소를 막는다(ops-hosts.ts).
  if (adsAliases.includes(url.hostname)) return `https://${adsHost}${url.pathname}${url.search}`
  if (url.pathname !== '/') return null
  return `${url.hostname === adsHost ? ADS_HOME : '/ops'}${url.search}`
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

export async function applySiteRules(url: URL, render: () => Promise<Response>, hosts: OpsHosts = OPS_HOSTS): Promise<Response> {
  const location = redirectLocation(url, hosts)
  if (location) return withSecurityHeaders(new Response(null, { status: 307, headers: { Location: location } }))
  return withSecurityHeaders(await render())
}
