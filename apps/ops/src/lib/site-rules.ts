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
  // 링크에 마우스를 올리면 크롬이 그 화면을 미리 그려 둔다(src/pages/links.json.ts).
  ['Speculation-Rules', '"/links.json"'],
]

/**
 * 새 자리로 옮긴 옛 주소. 즐겨찾기와 메신저에 남은 링크가 그대로 열린다. astro.config 의 redirects 는 미들웨어보다 먼저 돌아 보안 헤더가
 * 빠지고, 브라우저가 영구히 기억하는 301 로 나가서 쓰지 않는다.
 */
const MOVED: Record<string, string> = {
  '/ops/users': '/ops/use', '/ops/growth': '/ops/use', '/ops/signup-72h': '/ops/use', '/ops/coaching': '/ops/use?tab=coaching', '/ops/reading': '/ops/use?tab=reading',
  '/ops/social': '/ops/acquisition?tab=posts', '/ops/ads': '/ops/acquisition?tab=ads', '/ops/features': '/ops/feedback', '/ops/ai': '/ops/system?tab=ai',
  '/ops/session-rows': '/ops/sessions', '/ops/advisors': '/ops/sessions?who=advisor',
}

function redirectLocation(url: URL, { ads: [adsHost, ...adsAliases] }: OpsHosts): string | null {
  // 광고 차단기가 `ads.` 주소를 막는다(ops-hosts.ts).
  if (adsAliases.includes(url.hostname)) return `https://${adsHost}${url.pathname}${url.search}`
  const path = url.pathname.replace(/\/$/, '')
  if (path) return MOVED[path] ?? (path.startsWith('/ops/langfuse/') ? path.replace('langfuse', 'sessions') : null)
  return `${url.hostname === adsHost ? ADS_HOME : '/ops'}${url.search}`
}

export async function applySiteRules(url: URL, render: () => Promise<Response>, hosts: OpsHosts = OPS_HOSTS): Promise<Response> {
  const location = redirectLocation(url, hosts)
  const response = location ? new Response(null, { status: 307, headers: { Location: location } }) : await render()
  const missing = SECURITY_HEADERS.filter(([name]) => !response.headers.has(name))
  try {
    for (const [name, value] of missing) response.headers.set(name, value)
    return response
  } catch {
    // Response.redirect() 가 만든 응답은 헤더를 고칠 수 없어 새로 만든다.
    const { body, status, statusText, headers } = response
    return new Response(body, { status, statusText, headers: [...headers, ...missing] })
  }
}
