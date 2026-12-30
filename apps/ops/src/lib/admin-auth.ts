/**
 * /ops 비밀번호 로그인.
 *
 * 비밀번호는 `ADMIN_PASSWORD` 환경변수 하나다. 이 로그인이 지키는 것은 운영 지표와 `/ops/sessions` 의 배우 영상·대화
 * 원문, 블로그 글쓰기와 앱 광고 관리다. 그래서 비밀번호를 길게 쓰고, 틀린 시도는 방문자마다 센다(login-limit.ts).
 */

import { requireEnv } from './env'
import { isAdsHost } from './ads-host'
import { clearFailures, isBlocked, recordFailure, visitorOf } from './login-limit'

const COOKIE = 'acttub_ops'
const MAX_AGE = 60 * 60 * 8 // 8시간

function enc(s: string) {
  return new TextEncoder().encode(s)
}

/** 글자 수가 다르거나 내용이 달라도 걸리는 시간이 같도록 비교한다. */
function timingSafeEqual(a: string, b: string) {
  const ab = enc(a)
  const bb = enc(b)
  let diff = ab.length ^ bb.length
  const len = Math.max(ab.length, bb.length)
  for (let i = 0; i < len; i++) diff |= (ab[i] ?? 0) ^ (bb[i] ?? 0)
  return diff === 0
}

async function hmac(secret: string, data: string) {
  const key = await crypto.subtle.importKey(
    'raw',
    enc(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign']
  )
  const sig = await crypto.subtle.sign('HMAC', key, enc(data))
  return btoa(String.fromCharCode(...new Uint8Array(sig)))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '')
}

/**
 * ads.acttub.com(광고 관리 전용 주소)은 비밀번호가 따로다(ADS_ADMIN_PASSWORD). 세션도 따로 서명해서
 * 광고 관리 쿠키로는 ops.acttub.com 의 다른 화면에 들어갈 수 없게 한다(sessionScope).
 */
type Scope = 'ops' | 'ads'
const scopeOf = (url: string | URL): Scope => (isAdsHost(new URL(url)) ? 'ads' : 'ops')

export type LoginDenied = { status: 200 | 429; message: string }

/** 맞으면 null, 아니면 화면에 보일 까닭을 준다. */
export async function checkPassword(input: string, request: Request): Promise<LoginDenied | null> {
  const scope = scopeOf(request.url)
  // 주소마다 비밀번호가 다르므로 따로 센다. 한쪽을 맞혀도 다른 쪽 횟수는 지워지지 않는다.
  const key = `${scope} ${visitorOf(request.headers)}`
  if (isBlocked(key)) return { status: 429, message: '비밀번호를 여러 번 틀렸습니다. 10분 뒤에 다시 시도해 주세요.' }
  if (timingSafeEqual(input, requireEnv(scope === 'ads' ? 'ADS_ADMIN_PASSWORD' : 'ADMIN_PASSWORD'))) {
    clearFailures(key)
    return null
  }
  // 늦추기 전에 센다. 한꺼번에 보낸 요청도 열 번까지만 견줘 본다.
  recordFailure(key)
  await new Promise((done) => setTimeout(done, 500))
  return { status: 200, message: '비밀번호가 틀렸습니다.' }
}

export const COOKIE_NAME = COOKIE

/**
 * Astro.cookies 로 심어야 한다. `Astro.response.headers` 에 Set-Cookie 를 붙이면
 * `Astro.redirect()` 가 새 Response 를 만들면서 그 헤더를 버린다.
 *
 * Secure 는 https 에서만 붙인다 — http 로컬 개발에서는 브라우저가 저장하지 않는다.
 */
export function cookieOptions(secure: boolean) {
  return {
    path: '/',
    httpOnly: true,
    secure,
    sameSite: 'strict' as const,
    maxAge: MAX_AGE,
  }
}

/** 범위(ops·광고)와 만료를 따로 떼어 서명한다. 한 범위의 서명은 다른 범위에서 맞지 않는다. */
const sign = (scope: Scope, expires: string) => hmac(requireEnv('ADMIN_SECRET'), JSON.stringify([scope, expires]))

export async function makeSessionValue(request: Request) {
  const expires = String(Math.floor(Date.now() / 1000) + MAX_AGE)
  return `${expires}.${await sign(scopeOf(request.url), expires)}`
}

export async function isLoggedIn(request: Request): Promise<boolean> {
  const raw = request.headers.get('cookie') ?? ''
  const [, expires, sig] = raw.match(new RegExp(`(?:^|;\\s*)${COOKIE}=(\\d+)\\.([^;.]+)(?:;|$)`)) ?? []
  if (!expires || !timingSafeEqual(sig, await sign(scopeOf(request.url), expires))) return false
  return Number(expires) > Math.floor(Date.now() / 1000)
}
