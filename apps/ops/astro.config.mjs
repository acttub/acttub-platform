import { defineConfig } from 'astro/config'
import node from '@astrojs/node'
import { parseOpsHosts } from './src/lib/ops-hosts'

const hosts = parseOpsHosts(process.env)

/** 모든 화면을 요청 때 그린다. 미리 구워 두는 것은 없다. */
export default defineConfig({
  site: `https://${hosts.site}`,
  output: 'server',
  // 가장 큰 본문은 광고·블로그 그림(2MB)이다. 양식은 src/lib/form-body.ts 가 더 작게 끊는다.
  adapter: node({ mode: 'standalone', bodySizeLimit: 3 * 1024 * 1024 }),
  // Astro 는 이 목록에 맞는 Host·X-Forwarded-Proto 만 Astro.url 에 쓰고, 맞지 않으면 http://localhost:<포트> 로 본다.
  security: {
    allowedDomains: [hosts.site, ...hosts.ads].map((hostname) => ({ hostname, protocol: 'https' })),
  },
  /** 새 화면으로 옮긴 옛 주소. */
  redirects: Object.fromEntries(Object.entries({
    '/ops/session-rows': '/ops/sessions', '/ops/advisors': '/ops/sessions?who=advisor', '/ops/langfuse/[id]': '/ops/sessions/[id]',
  }).map(([from, destination]) => [from, { status: 302, destination }])),
  vite: {
    // 작은 스크립트도 화면에 적지 않고 파일로 낸다. 보안 헤더(CSP, src/lib/site-rules.ts)가 화면에 적힌 것을 막는다.
    build: { assetsInlineLimit: 0 },
    define: { __OPS_HOSTS__: JSON.stringify(hosts) },
  },
})
