import { defineMiddleware, sequence } from 'astro:middleware'
import { isLoggedIn } from './lib/admin-auth'
import { adsRoute, isAdsHost } from './lib/ads-host'
import { FormTooLarge } from './lib/form-body'
import { gate } from './lib/gate'
import { applySiteRules } from './lib/site-rules'

// 광고 관리 주소는 광고 관리만 연다(규칙은 src/lib/ads-host.ts 머리말).
const adsHostRoutes = defineMiddleware(async (context, next) => {
  if (!isAdsHost(context.url)) return next()
  const route = adsRoute(context.url.pathname, await isLoggedIn(context.request))
  if (route.kind !== 'redirect') return next()
  return new Response(null, {
    status: 302,
    headers: { Location: route.location, 'Cache-Control': 'private, no-store', 'X-Robots-Tag': 'noindex, nofollow' },
  })
})

const formLimit = defineMiddleware(async (_context, next) => {
  try {
    return await next()
  } catch (error) {
    if (!(error instanceof FormTooLarge)) throw error
    return new Response('보낸 내용이 너무 큽니다.', { status: 413, headers: { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'private, no-store' } })
  }
})

export const onRequest = sequence((context, next) => applySiteRules(context.url, () => next()), formLimit, adsHostRoutes, gate)
