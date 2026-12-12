import { defineMiddleware, sequence } from 'astro:middleware'
import { isLoggedIn } from './lib/admin-auth'
import { adsRoute, isAdsHost } from './lib/ads-host'
import { deriveApp } from './lib/app-analytics'
import { readSnapshot } from './lib/ops-data'
import { applySiteRules } from './lib/site-rules'

/**
 * /ops 요약에는 코어 DB 기반 사람 수만 있어서 Firebase 앱 지표가 없는 것처럼 보였다.
 *
 * 웹 코어 사용자와 앱 GA4 사용자는 같은 사람일 수 있으므로 두 숫자를 합산하지 않는다.
 * 대신 앱의 오늘/7일 활성 사용자와 7일 세션을 별도 타일로 붙여, 모집단 정의를 유지한
 * 채 요약 화면에서도 앱 상태를 바로 볼 수 있게 한다.
 */
const opsRoutes = defineMiddleware(async (context, next) => {
  // ads.acttub.com 은 광고 관리만 연다(규칙은 src/lib/ads-host.ts 머리말).
  if (isAdsHost(context.url)) {
    const route = adsRoute(context.url.pathname, await isLoggedIn(context.request))
    if (route.kind === 'redirect') {
      return new Response(null, {
        status: 302,
        headers: { Location: route.location, 'Cache-Control': 'private, no-store', 'X-Robots-Tag': 'noindex, nofollow' },
      })
    }
    return next()
  }

  const response = await next()

  // 요약 구역(ops-summary)은 2026-09-09 개편으로 /ops/all 로 옮겨 갔다. 개요(/ops)는 앱 지표를 직접 그린다.
  if (context.url.pathname !== '/ops/all' || response.status !== 200) return response
  if (!response.headers.get('content-type')?.includes('text/html')) return response

  const loggedIn = await isLoggedIn(context.request)
  if (!loggedIn) return response

  let app = deriveApp(null)
  try {
    const { snapshot } = await readSnapshot(true)
    app = deriveApp(snapshot.sections.app)
  } catch {
    // 본문 렌더는 이미 성공했다. 앱 보조 타일 때문에 /ops 전체를 실패시키지 않는다.
    return response
  }
  if (!app.ok) return response

  const html = await response.text()
  // ⚠️ text() 를 부른 순간 원본 본문은 소비된다. 이 아래에서는 원본 response 를 돌려주면 안 된다 —
  // 빈 본문 + "ReadableStream is locked" 로 죽는다(2026-09-09 두 번 겪음). 항상 읽은 html 로 새 응답을 만든다.
  const rebuild = (body: string) => {
    const headers = new Headers(response.headers)
    headers.delete('content-length')
    return new Response(body, { status: response.status, statusText: response.statusText, headers })
  }
  const nf = new Intl.NumberFormat('ko-KR')
  const count = (value: number | null) => value == null ? '—' : nf.format(value)
  const sessions7d = app.platforms.reduce(
    (sum, row) => sum + (typeof row.sessions_7d === 'number' ? row.sessions_7d : 0),
    0,
  )
  const sessionsKnown = app.platforms.some((row) => typeof row.sessions_7d === 'number')

  const tile = `
      <div class="tile" data-app-summary>
        <span class="tile-key">앱 활성</span>
        <strong class="tile-val">${count(app.active.today)}</strong>
        <span class="tile-sub">
          오늘 활성 · 최근 7일 ${count(app.active.d7)}명 · 앱 세션 7일 ${sessionsKnown ? nf.format(sessions7d) : '—'}회
        </span>
      </div>`

  const summaryPattern = /(<section class="ops-summary" aria-label="요약">)([\s\S]*?)(<\/section>)/
  if (!summaryPattern.test(html)) return rebuild(html)
  const patched = html.replace(summaryPattern, (_all, open, body, close) => `${open}${body}${tile}${close}`)

  return rebuild(patched)
})

export const onRequest = sequence((context, next) => applySiteRules(context.url, () => next()), opsRoutes)
