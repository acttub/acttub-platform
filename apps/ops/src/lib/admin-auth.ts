/**
 * /ops 비밀번호 로그인.
 *
 * ⚠️ 읽고 넘어갈 것 — 이 방식이 지키는 것과 못 지키는 것
 *
 * 비밀번호는 `ADMIN_PASSWORD` 환경변수다. 짧은 숫자 비밀번호(예: 생년)는
 * **공격자가 병렬로 시도하면 금방 뚫린다.** 아래 지연은 한 요청을 늦출 뿐이고,
 * 서버리스 함수는 요청마다 따로 뜨므로 전역 시도 횟수 제한을 걸 수 없다.
 * (제대로 하려면 Vercel KV 같은 공유 저장소가 필요하다.)
 *
 * ⚠️ **coo001.com 에 있던 때와 달리 뚫렸을 때 잃는 것이 크다.** 거기서 이 로그인이
 * 지키던 건 개인 사이트 소개글이었지만, 여기서는 운영 지표 전체와 `/ops/sessions`
 * 의 **배우 세션 영상·대화 원문**이다. 그래서 비밀번호는 짧은 숫자가 아니라 길게 쓴다
 * (앞으로 진짜 필요한 건 시도 횟수 제한이다 — 아직 없다).
 *
 * 남은 피해 범위 제한:
 *  · GitHub 토큰은 데이터 저장소의 `contents` 하나만 갖는다 (github-write.ts).
 *  · 이 화면에는 삭제·설정 변경 기능이 없다. 쓰기는 리롤 요청 파일 하나뿐이다.
 */

import { requireEnv } from './env'
import { isAdsHost } from './ads-host'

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

function secret() {
  return requireEnv('ADMIN_SECRET')
}

/**
 * ads.acttub.com(광고 관리 전용 주소)은 비밀번호가 따로다(ADS_ADMIN_PASSWORD). 세션도 따로 서명해서
 * 광고 관리 쿠키로는 ops.acttub.com 의 다른 화면에 들어갈 수 없게 한다(sessionScope).
 */
const scopeOf = (url?: URL | null): string => (url && isAdsHost(url) ? 'ads:' : '')

export async function checkPassword(input: string, url?: URL | null): Promise<boolean> {
  const expected = scopeOf(url) ? requireEnv('ADS_ADMIN_PASSWORD') : requireEnv('ADMIN_PASSWORD')
  const ok = timingSafeEqual(input, expected)
  // 틀렸을 때만 늦춘다. 한 연결 기준 초당 1회로 묶는 정도의 효과다.
  if (!ok) await new Promise((r) => setTimeout(r, 1000))
  return ok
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

export async function makeSessionValue(url?: URL | null) {
  const payload = String(Math.floor(Date.now() / 1000) + MAX_AGE)
  return `${payload}.${await hmac(secret(), scopeOf(url) + payload)}`
}

export async function isLoggedIn(request: Request): Promise<boolean> {
  const raw = request.headers.get('cookie') ?? ''
  const m = raw.match(new RegExp(`(?:^|;\\s*)${COOKIE}=([^;]+)`))
  if (!m) return false
  const [payload, sig] = m[1].split('.')
  if (!payload || !sig) return false
  let url: URL | null = null
  try { url = new URL(request.url) } catch { url = null }
  const expected = await hmac(secret(), scopeOf(url) + payload)
  if (!timingSafeEqual(sig, expected)) return false
  return Number(payload) > Math.floor(Date.now() / 1000)
}
