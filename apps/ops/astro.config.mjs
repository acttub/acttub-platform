import { defineConfig } from 'astro/config'
import node from '@astrojs/node'
import { ADS_HOSTS } from './src/lib/ads-host'

const site = 'https://ops.acttub.com'

/**
 * /ops 는 전부 요청 시점에 도는 화면이다(각 페이지의 `prerender = false`).
 * 정적으로 구울 것이 없어도 output 은 'static' 그대로 두고 어댑터로 서버 라우트를
 * 만든다 — coo001.com 에 있던 때와 같은 조합이라 동작 차이가 생기지 않는다.
 */
export default defineConfig({
  site,
  output: 'static',
  adapter: node({ mode: 'standalone' }),
  // Astro 는 이 목록에 맞는 Host·X-Forwarded-Proto 만 Astro.url 에 쓰고, 맞지 않으면 http://localhost:<포트> 로 본다.
  security: {
    allowedDomains: [new URL(site).hostname, ...ADS_HOSTS].map((hostname) => ({ hostname, protocol: 'https' })),
  },
  vite: {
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
