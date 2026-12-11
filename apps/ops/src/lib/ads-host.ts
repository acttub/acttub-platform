/**
 * ad.acttub.com 은 같은 ops 배포를 광고 관리 전용 주소로 연다(SOMA-876).
 * 로그인은 ops 와 같은 비밀번호 화면이지만 비밀번호(ADS_ADMIN_PASSWORD)와 세션 서명이 따로다(admin-auth.ts).
 * 그래서 광고 관리 비밀번호로는 광고 관리만 열리고 ops 의 다른 화면은 열리지 않는다.
 */
// ads.acttub.com 은 광고 차단기가 `ads.` 주소의 CSS·JS 를 막아서 화면이 깨진다(2026-10-29 확인). ad.acttub.com 을 쓰고
// ads.acttub.com 으로 오면 site-rules.ts 가 ad.acttub.com 으로 넘긴다.
export const ADS_HOSTS = new Set(['ad.acttub.com', 'ads.acttub.com'])

export const ADS_HOME = '/ops/app-ads'

/** 광고 관리 주소에서 그대로 열어 주는 경로. 나머지 /ops 화면은 광고 관리로 돌려보낸다. */
const ADS_PATHS = new Set(['/ops/app-ads', '/ops/app-ads.json', '/ops/app-ads-image.json'])

export function isAdsHost(url: URL): boolean {
  return ADS_HOSTS.has(url.hostname.toLowerCase())
}

export type AdsRoute = { kind: 'pass' } | { kind: 'redirect'; location: string } | { kind: 'login' }

/**
 * 광고 관리 주소에서 경로별로 할 일을 정한다.
 * - 정적 파일(점이 있는 경로, /_astro/)과 광고 관리 경로는 그대로 통과
 * - /ops 는 로그인 화면 자리(비밀번호 폼과 로그아웃을 받는 곳)라서, 로그인 전에는 통과하고 로그인 뒤에는 광고 관리로
 * - 그 밖의 경로는 광고 관리로
 */
export function adsRoute(pathname: string, loggedIn: boolean): AdsRoute {
  const path = pathname.replace(/\/$/, '') || '/'
  if (path.startsWith('/_astro/') || /\.[a-z0-9]+$/i.test(path) && !path.startsWith('/ops/')) return { kind: 'pass' }
  if (ADS_PATHS.has(path)) return { kind: 'pass' }
  if (path === '/ops') return loggedIn ? { kind: 'redirect', location: ADS_HOME } : { kind: 'login' }
  return { kind: 'redirect', location: ADS_HOME }
}
