/**
 * /ops 로 들어오는 문 하나. 로그인하지 않은 요청은 화면이나 JSON 코드까지 가지 않는다.
 * 비밀번호 양식을 받는 일과 「어디에도 담아 두지 말 것」 헤더도 여기서만 한다.
 */
import type { APIContext, MiddlewareNext } from 'astro'
import { checkPassword, COOKIE_NAME, isLoggedIn, signIn } from './admin-auth'
import { readForm } from './form-body'
import { recall } from './page-memory'

/** 사람 이름, 회원이 쓴 글, 서명 주소, 돈이 있는 곳. 바깥 링크를 눌러도 이 주소를 알리지 않는다. */
const NO_REFERRER = /^\/ops\/((actors|sessions|reading-sessions|challenge-videos|uploads|challenges|posters|app-ads|blog)(\/.*)?|parts\/.*|subscribers|reports|inquiries|feedback|acquisition|system|.*\.json)$/
/** 화면이 아니라 화면 안에 채울 것을 주는 주소. 비밀번호를 묻는 화면 대신 401 로 답한다. */
const ANSWERS = /\.json$|^\/ops\/parts\//

async function enter(context: APIContext, path: string, next: MiddlewareNext) {
  const { url, request, cookies, locals, redirect } = context
  const answers = ANSWERS.test(path)
  let denied
  if (!answers && request.method === 'POST') {
    locals.form = await readForm(request)
    const action = locals.form.get('action')
    if (action === 'login') {
      denied = await checkPassword(String(locals.form.get('password') ?? ''), request)
      if (!denied) {
        signIn(cookies, request)
        // 보려던 화면으로 바로 간다.
        return redirect(path + url.search)
      }
    }
    if (action === 'logout') {
      cookies.delete(COOKIE_NAME, { path: '/' })
      return redirect('/ops')
    }
  }
  if (isLoggedIn(request)) return recall(context, next)
  if (answers) return Response.json({ error: '로그인이 풀렸어요. 화면을 새로 열어 주세요.' }, { status: 401 })
  // 로그인이 풀린 뒤에 누른 단추(「다시 받기」)는 받지 않는다. 새로고침해도 다시 보내지 않게 주소로 돌려보낸다.
  if (request.method === 'POST' && !denied) return redirect(path)
  locals.login = { ...denied }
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
