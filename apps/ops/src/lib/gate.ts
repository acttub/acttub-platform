/**
 * /ops 로 들어오는 문 하나. 로그인하지 않은 요청은 화면이나 JSON 코드까지 가지 않는다.
 * 비밀번호 양식을 받는 일과 「어디에도 담아 두지 말 것」 헤더도 여기서만 한다.
 */
import type { APIContext, MiddlewareNext } from 'astro'
import { checkPassword, COOKIE_NAME, isLoggedIn, signIn } from './admin-auth'
import { readForm } from './form-body'
import { recall } from './page-memory'

/** 로그인 전에 그 자리에서 비밀번호를 묻는 화면과 제목. 다른 화면은 /ops 로 보낸다. */
const ASKS_HERE: [RegExp, string][] = [
  [/^\/ops$/, '운영 모니터링'],
  [/^\/ops\/sessions$/, '코칭 영상·대화'],
  [/^\/ops\/session-rows$/, '세션 표'],
  [/^\/ops\/advisors$/, '자문단 기록'],
  [/^\/ops\/subscribers$/, '구독'],
  [/^\/ops\/langfuse\/[^/]+$/, 'LLM 원문'],
]
/** 사람 이름이나 서명 주소가 있는 곳. 바깥 링크를 눌러도 이 주소를 알리지 않는다. */
const NO_REFERRER = /^\/ops\/(sessions|advisors|subscribers|uploads|challenge-videos|reading-sessions|app-ads|blog|.*\.json)$/

async function enter(context: APIContext, path: string, next: MiddlewareNext) {
  const { url, request, cookies, locals, redirect } = context
  const title = ASKS_HERE.find(([pattern]) => pattern.test(path))?.[1]
  let denied
  if (title && request.method === 'POST') {
    locals.form = await readForm(request)
    const action = locals.form.get('action')
    if (action === 'login') {
      denied = await checkPassword(String(locals.form.get('password') ?? ''), request)
      if (!denied) {
        signIn(cookies, request)
        return redirect(path)
      }
    }
    if (action === 'logout') {
      cookies.delete(COOKIE_NAME, { path: '/' })
      return redirect('/ops')
    }
  }
  if (isLoggedIn(request)) return recall(context, next)
  if (path.endsWith('.json')) return Response.json({ error: '로그인이 필요합니다.' }, { status: 401 })
  if (!title) return redirect('/ops')
  // 로그인이 풀린 뒤에 누른 단추(「지금 다시 수집」)는 받지 않는다. 새로고침해도 다시 보내지 않게 주소로 돌려보낸다.
  if (request.method === 'POST' && !denied) return redirect(path)
  locals.login = { title, ...denied }
  return next(new Request(new URL('/ops/login', url), { headers: request.headers }))
}

export async function gate(context: APIContext, next: MiddlewareNext): Promise<Response> {
  // 고른 화면(routePattern)도 본다. Astro 가 주소를 우리와 다르게 읽어도 /ops 화면이면 막는다.
  const path = [context.url.pathname, context.routePattern].find((at) => /^\/ops(\/|$)/.test(at))?.replace(/\/$/, '')
  if (!path) return next()
  const response = await enter(context, path, next)
  response.headers.set('Cache-Control', 'private, no-store')
  response.headers.set('X-Robots-Tag', 'noindex, nofollow')
  if (NO_REFERRER.test(path)) response.headers.set('Referrer-Policy', 'no-referrer')
  return response
}
