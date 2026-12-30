/**
 * 지난번에 그린 화면을 바로 주고, 15초가 지난 것이면 답을 보낸 뒤 새 숫자로 다시 그려 둔다. 연 화면은 <body data-ask> 의
 * 주소로 「새로 그린 것이 있나」를 묻고, 있으면 스스로 다시 연다(ops-refresh.ts).
 *
 * 로그인을 확인한 요청만 여기로 온다(gate.ts). 아래 적은 화면만 기억한다. 돈(구독), 고치는 화면(광고 관리·블로그), 영상 주소를
 * 싣는 화면(코칭 영상·자문단·챌린지 영상), 회원이 쓴 글을 싣는 화면(리뷰·리딩 대본과 전사)은 적지 않는다. 회원이 지운 글이
 * 하루 동안 남기 때문이다. 로그인한 사람이 무엇이든 보내면(POST) 모두 잊는다.
 */
import { hash } from 'node:crypto'
import { setTimeout as sleep } from 'node:timers/promises'
import type { APIContext, MiddlewareNext } from 'astro'
import { sum } from './rows'
import { behind } from './shared-read'

const PAGES = /^\/ops(\/(acquisition|ads|ai|challenges|coaching|growth|reading|session-rows|signup-72h|social|system|uploads|users))?$/
const FRESH_MS = 15_000 // 저장본을 GitHub 에 다시 묻는 간격(snapshot-source.ts)과 같다
const KEEP_MS = 24 * 60 * 60_000
const MAX_BYTES = 32 * 1024 * 1024 // 컨테이너 512MB 가운데 화면을 그릴 때 쓰는 몫을 남긴다

type Page = { body: Uint8Array<ArrayBuffer>; headers: Headers; mark: string; at: number }
// 잊을 때 통째로 바꾼다. 그 전에 시작한 그리기는 버린 쪽에 적으므로 옛 화면이 되살아나지 않는다.
let pages = new Map<string, Page>()
let drawing = new Map<string, Promise<void>>()

export function forgetPages(): void {
  pages = new Map()
  drawing = new Map()
}

async function draw(key: string, next: MiddlewareNext): Promise<Page | Response> {
  const kept = pages
  const response = await next()
  if (response.status !== 200 || !response.headers.get('Content-Type')?.startsWith('text/html')) return response
  const html = await response.text()
  // 「5분 전」은 브라우저가 고쳐 쓰므로 달라진 것으로 치지 않는다.
  const mark = hash('sha256', html.replace(/(data-elapsed[^>]*>)[^<]*/g, '$1'))
  const ask = `/ops/latest.json?${new URLSearchParams({ page: key, drawn: mark })}`.replace('&', '&amp;')
  const body = new TextEncoder().encode(html.replace('<body', `<body data-ask="${ask}"`))
  const page = { body, headers: response.headers, mark, at: Date.now() }
  kept.delete(key) // 지우고 넣어야 맨 뒤로 간다. 넘치면 맨 앞, 곧 가장 오래 그리지 않은 화면부터 버린다.
  kept.set(key, page)
  const size = () => sum([...kept.values()].map((each) => each.body.length))
  while (kept.size > 1 && size() > MAX_BYTES) kept.delete(kept.keys().next().value!)
  return page
}

/** 답을 먼저 내보낸 뒤에 그린다. 그리는 동안에는 서버가 다른 일을 못 한다. */
function drawBehind(key: string, next: MiddlewareNext): void {
  const [kept, busy] = [pages, drawing]
  if (busy.has(key)) return
  const job = sleep(30)
    .then(() => behind.run(true, () => draw(key, next)))
    .then((page) => { if (page instanceof Response) throw new Error(`HTTP ${page.status}`) })
    .catch((error) => {
      // 묵은 화면으로 고장을 가리지 않는다. 잊어 두면 다음에 열 때 까닭이 그대로 보인다.
      kept.delete(key)
      console.error('화면을 다시 그리지 못했다', key.split('?')[0], error)
    })
    .finally(() => busy.delete(key))
  busy.set(key, job)
}

export async function recall({ request, url }: APIContext, next: MiddlewareNext): Promise<Response> {
  if (!/^(GET|HEAD)$/.test(request.method)) return next().finally(forgetPages)
  if (request.method !== 'GET' || !PAGES.test(url.pathname.replace(/\/$/, ''))) return next()
  const key = url.host + url.pathname + url.search
  // 칸 하나만 바꿔 끼우는 요청(Admin.astro)은 새로 그린 것이 있는지 다시 묻지 않으므로 묵은 화면을 주지 않는다.
  const keep = request.headers.get('Cache-Control') === 'no-cache' ? FRESH_MS : KEEP_MS
  const old = pages.get(key)
  const age = old ? Date.now() - old.at : Infinity
  const page = old && age < keep ? old : await draw(key, next)
  if (page instanceof Response) return page
  if (page === old && age > FRESH_MS) drawBehind(key, next)
  return new Response(page.body, { headers: page.headers })
}

/** 연 화면(`mark`)보다 새로 그린 것이 있나. 그리는 중이면 끝날 때까지 기다린다. */
export async function redrawn(key: string, mark: string | null): Promise<boolean> {
  await drawing.get(key)
  return pages.get(key)?.mark !== mark
}
