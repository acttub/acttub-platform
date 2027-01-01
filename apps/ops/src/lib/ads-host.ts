/**
 * 광고 관리 주소(ad.acttub.com, 목록은 ops-hosts.ts)는 같은 ops 배포를 광고 관리 전용으로 연다(SOMA-876).
 * 로그인은 ops 와 같은 비밀번호 화면이지만 비밀번호(ADS_ADMIN_PASSWORD)와 세션 서명이 따로다(admin-auth.ts).
 * 그래서 광고 관리 비밀번호로는 광고 관리만 열리고 ops 의 다른 화면은 열리지 않는다.
 */
import { OPS_HOSTS, type OpsHosts } from './ops-hosts'

export const ADS_HOME = '/ops/app-ads'

/** 광고 관리 주소에서 그대로 열어 주는 화면과 요청. 광고 하나의 주소는 그 모양까지 맞아야 연다. 나머지는 광고 관리로 돌려보낸다. */
const ADS_PATHS = /^\/ops\/(app-ads(\.json|-image\.json|\/new|\/[0-9a-f-]{36}(\/edit)?)?)$/

export function isAdsHost(url: URL, hosts: OpsHosts = OPS_HOSTS): boolean {
  return hosts.ads.includes(url.hostname.toLowerCase())
}

/** 이 주소에서 여는 화면인가. 광고 관리 주소에서는 광고 관리와 정적 파일(점이 있는 경로, /_astro/)만 연다. */
export function opensHere(url: URL): boolean {
  if (!isAdsHost(url)) return true
  const path = url.pathname.replace(/\/$/, '')
  return ADS_PATHS.test(path) || path.startsWith('/_astro/') || (/\.[a-z0-9]+$/i.test(path) && !path.startsWith('/ops/'))
}
