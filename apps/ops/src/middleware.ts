import type { MiddlewareHandler } from 'astro'
import { sequence } from 'astro/middleware'
import { ADS_HOME, opensHere } from './lib/ads-host'
import { FormTooLarge } from './lib/form-body'
import { gate } from './lib/gate'
import { readSnapshot } from './lib/ops-data'
import { applySiteRules } from './lib/site-rules'

// 켜진 뒤 첫 요청(컨테이너의 상태 확인)이 이 파일을 부른다. 그때 저장본과 운영 숫자를 받아 두어, 배포하고 5분 안에 처음 여는
// 화면이 기다리지 않게 한다. 실패하면 여는 사람이 다시 받고 까닭을 본다.
if (import.meta.env.PROD) readSnapshot().catch(() => {})

const formLimit: MiddlewareHandler = async (_context, next) => {
  try {
    return await next()
  } catch (error) {
    if (!(error instanceof FormTooLarge)) throw error
    return new Response('보낸 내용이 너무 큽니다.', { status: 413, headers: { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'private, no-store' } })
  }
}

/** 광고 관리 주소는 로그인한 뒤에도 광고 관리만 연다. 로그인과 로그아웃은 그 주소에서도 문이 받으므로, 문이 화면을 부를 때 본다. */
const door: MiddlewareHandler = (context, next) =>
  gate(context, async (loginPage) => {
    if (loginPage || opensHere(context.url)) return next(loginPage)
    return new Response(null, { status: 302, headers: { Location: ADS_HOME, 'Cache-Control': 'private, no-store' } })
  })

export const onRequest = sequence((context, next) => applySiteRules(context.url, () => next()), formLimit, door)
