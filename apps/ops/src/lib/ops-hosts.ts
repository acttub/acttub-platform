/**
 * ops 와 광고 관리를 여는 호스트 이름. Astro 가 security.allowedDomains 를 빌드 매니페스트에 굽기 때문에 실행 때 바꿀 수 없다.
 * 그래서 astro.config.mjs 가 빌드 환경의 OPS_HOST·OPS_ADS_HOSTS 를 한 번 읽어 allowedDomains 와 서버 코드(__OPS_HOSTS__)에 함께 굽는다.
 */
export type OpsHosts = {
  /** 전체 운영 화면 주소. */
  site: string
  /** 광고 관리만 여는 주소. 첫째가 정본이고 나머지로 오면 첫째로 넘긴다(site-rules.ts). */
  ads: readonly string[]
}

// 값이 없으면 운영 주소다(로컬·CI·테스트). ads.acttub.com 은 광고 차단기가 `ads.` 주소의 CSS·JS 를 막아서 화면이 깨진다
// (2026-10-29 확인). 그래서 ad.acttub.com 이 정본이다.
const DEFAULT_SITE = 'ops.acttub.com'
const DEFAULT_ADS = 'ad.acttub.com,ads.acttub.com'

const HOSTNAME = /^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*$/

export function parseOpsHosts(env: { OPS_HOST?: string; OPS_ADS_HOSTS?: string }): OpsHosts {
  const siteValue = env.OPS_HOST?.trim()
  const adsValue = env.OPS_ADS_HOSTS?.trim()
  if (!siteValue !== !adsValue) throw new Error('OPS_HOST 와 OPS_ADS_HOSTS 중 하나만 있다. 둘 다 넣거나 둘 다 비운다.')
  const site = siteValue || DEFAULT_SITE
  const ads = (adsValue || DEFAULT_ADS).split(',').map((host) => host.trim())
  const all = [site, ...ads]
  const invalid = all.filter((host) => !HOSTNAME.test(host))
  if (invalid.length) {
    throw new Error(`OPS_HOST·OPS_ADS_HOSTS 에 호스트 이름이 아닌 값이 있다: ${invalid.map((host) => JSON.stringify(host)).join(', ')} (소문자 호스트 이름만, 예 ops.acttub.com)`)
  }
  if (new Set(all).size !== all.length) {
    throw new Error(`OPS_HOST·OPS_ADS_HOSTS 에 같은 호스트가 두 번 있다: ${all.join(', ')}`)
  }
  return { site, ads }
}

declare const __OPS_HOSTS__: OpsHosts | undefined

/** 빌드가 구운 값. define 없이 불러오면(vitest, astro.config.mjs) 기본값이다. */
export const OPS_HOSTS: OpsHosts = typeof __OPS_HOSTS__ === 'undefined' ? parseOpsHosts({}) : __OPS_HOSTS__
