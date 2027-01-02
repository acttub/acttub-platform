/**
 * /ops 비밀번호 로그인. 지키는 것은 운영 지표와 배우 영상·대화 원문, 블로그 글쓰기와 앱 광고 관리다. 그래서 비밀번호를 길게 쓰고,
 * 틀린 시도는 방문자마다 센다(login-limit.ts).
 *
 * 광고 관리 주소(ads-host.ts)는 비밀번호가 따로다. 세션도 주소의 범위를 넣어 서명하므로 한쪽 쿠키로는 다른 쪽에 못 들어간다.
 */
import { createHmac, hash, timingSafeEqual } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'
import type { AstroCookies } from 'astro'
import { isAdsHost } from './ads-host'
import { requireEnv } from './env'
import { clearFailures, isBlocked, recordFailure, visitorOf } from './login-limit'

export const COOKIE_NAME = 'acttub_ops'
const MAX_AGE = 60 * 60 * 8 // 8시간

const scopeOf = (request: Request) => (isAdsHost(new URL(request.url)) ? 'ads' : 'ops')

/** 글자 수가 다르거나 내용이 달라도 걸리는 시간이 같도록 비교한다. */
const same = (a: string, b: string) => timingSafeEqual(hash('sha256', a, 'buffer'), hash('sha256', b, 'buffer'))

const sign = (request: Request, expires: string) =>
  createHmac('sha256', requireEnv('ADMIN_SECRET')).update(JSON.stringify([scopeOf(request), expires])).digest('base64url')

/** 맞으면 null, 아니면 화면에 보일 까닭을 준다. */
export async function checkPassword(input: string, request: Request): Promise<{ status: 200 | 429; message: string } | null> {
  const scope = scopeOf(request)
  // 주소마다 비밀번호가 다르므로 따로 센다. 한쪽을 맞혀도 다른 쪽 횟수는 지워지지 않는다.
  const key = `${scope} ${visitorOf(request.headers)}`
  if (isBlocked(key)) return { status: 429, message: '비밀번호를 여러 번 틀렸어요. 10분 뒤에 다시 넣어 주세요.' }
  if (same(input, requireEnv(scope === 'ads' ? 'ADS_ADMIN_PASSWORD' : 'ADMIN_PASSWORD'))) {
    clearFailures(key)
    return null
  }
  // 늦추기 전에 센다. 한꺼번에 보낸 요청도 열 번까지만 견줘 본다.
  recordFailure(key)
  await sleep(500)
  return { status: 200, message: '비밀번호가 맞지 않아요. 다시 넣어 주세요.' }
}

export function makeSessionValue(request: Request): string {
  const expires = String(Math.floor(Date.now() / 1000) + MAX_AGE)
  return `${expires}.${sign(request, expires)}`
}

/**
 * 응답 헤더에 직접 붙이면 redirect() 가 새 응답을 만들며 버리므로 cookies 로 심는다. Secure 는 https 에서만 붙인다. http 로컬
 * 개발에서는 브라우저가 저장하지 않는다.
 */
export const signIn = (cookies: AstroCookies, request: Request) =>
  cookies.set(COOKIE_NAME, makeSessionValue(request), {
    path: '/', httpOnly: true, secure: request.url.startsWith('https:'), sameSite: 'strict', maxAge: MAX_AGE,
  })

export function isLoggedIn(request: Request): boolean {
  const [, expires, signature] = request.headers.get('cookie')?.match(new RegExp(`(?:^|;\\s*)${COOKIE_NAME}=(\\d+)\\.([^;.]+)(?:;|$)`)) ?? []
  return Boolean(expires) && same(signature, sign(request, expires)) && Number(expires) > Math.floor(Date.now() / 1000)
}
