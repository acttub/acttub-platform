import { defineConfig } from 'astro/config'
import node from '@astrojs/node'
import { parseOpsHosts } from './src/lib/ops-hosts'

const hosts = parseOpsHosts(process.env)

/**
 * /ops 는 전부 요청 시점에 도는 화면이다(각 페이지의 `prerender = false`).
 * 정적으로 구울 것이 없어도 output 은 'static' 그대로 두고 어댑터로 서버 라우트를
 * 만든다 — coo001.com 에 있던 때와 같은 조합이라 동작 차이가 생기지 않는다.
 */
export default defineConfig({
  site: `https://${hosts.site}`,
  output: 'static',
  adapter: node({ mode: 'standalone' }),
  // Astro 는 이 목록에 맞는 Host·X-Forwarded-Proto 만 Astro.url 에 쓰고, 맞지 않으면 http://localhost:<포트> 로 본다.
  security: {
    allowedDomains: [hosts.site, ...hosts.ads].map((hostname) => ({ hostname, protocol: 'https' })),
  },
  vite: {
    define: { __OPS_HOSTS__: JSON.stringify(hosts) },
    ssr: {
      // es5-ext contains '#' directory names. Bundle this dependency family so
      // Vercel's URL-based file copier does not turn those paths into fragments.
      noExternal: [
        'google-play-scraper', 'memoizee', 'es5-ext', 'es6-iterator',
        'es6-symbol', 'es6-weak-map', 'd', 'event-emitter', 'lru-queue', 'timers-ext',
        'type', 'ext', 'esniff', 'is-promise', 'next-tick',
      ],
    },
  },
})
