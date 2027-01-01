import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { forgetPages, recall, redrawn } from './page-memory'
import { behind } from './shared-read'

let shown = '숫자 1'
let waits: (true | undefined)[] = []
/** 화면 하나를 그리는 일. 부른 때의 `shown` 이 화면에 적힌다. */
const draw = vi.fn(async () => {
  waits.push(behind.getStore())
  return page(shown)
})
const page = (text: string, minutes = 5) => new Response(`<html><body class="a"><b data-elapsed>${minutes}분 전</b>${text}</body></html>`, { headers: { 'Content-Type': 'text/html', 'X-Page': 'kept' } })

async function open(path = '/ops/users', { headers = {}, method = 'GET', render = draw as () => Promise<Response> } = {}) {
  const url = new URL(path, 'https://ops.acttub.com')
  const response = await recall({ url, request: new Request(url, { method, headers }) } as never, render as never)
  const html = await response.text()
  const ask = new URL(html.match(/data-ask="([^"]*)"/)?.[1].replaceAll('&amp;', '&') ?? '', url).searchParams
  return { response, html, changed: () => redrawn(ask.get('page')!, ask.get('drawn')) }
}
/** 다시 그릴 때가 되도록 기다린다. */
const later = (ms = 15_001) => vi.advanceTimersByTimeAsync(ms)

beforeEach(() => {
  vi.useFakeTimers()
  vi.spyOn(console, 'error').mockImplementation(() => {})
  forgetPages()
  draw.mockClear()
  shown = '숫자 1'
  waits = []
})
afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks() })

describe('기억한 화면', () => {
  it('15초 안에는 그대로 주고 다시 그리지 않는다. 머리말도 같다', async () => {
    const [first, second] = [await open(), await open()]
    expect(second.html).toBe(first.html)
    expect(second.response.headers.get('X-Page')).toBe('kept')
    await later(1_000)
    expect(draw).toHaveBeenCalledOnce()
    expect(await second.changed()).toBe(false)
  })

  it('15초가 지나면 지난 화면을 바로 주고, 뒤에서 새 숫자로 한 번만 다시 그린다', async () => {
    await open()
    await later()
    shown = '숫자 2'
    const [old, again] = [await open(), await open()]
    expect([old.html, again.html]).toEqual([expect.stringContaining('숫자 1'), expect.stringContaining('숫자 1')])
    const asked = old.changed()
    await later(100)
    expect(await asked).toBe(true)
    expect(draw).toHaveBeenCalledTimes(2)
    // 사람이 기다리는 그리기와 뒤에서 그리는 것을 가른다. 뒤에서는 운영 숫자를 새로 받을 때까지 기다린다.
    expect(waits).toEqual([undefined, true])
    const fresh = await open()
    expect(fresh.html).toContain('숫자 2')
    expect(await fresh.changed()).toBe(false)
  })

  it('「5분 전」만 달라졌으면 바뀐 것으로 치지 않는다', async () => {
    await open('/ops', { render: async () => page('숫자 1', 5) })
    await later()
    const old = await open('/ops', { render: async () => page('숫자 1', 6) })
    await later(100)
    expect(await old.changed()).toBe(false)
  })

  it('주소에 적힌 조건과 도메인마다 따로 기억한다', async () => {
    for (const path of ['/ops/users', '/ops/users?by=visit', 'https://ad.acttub.com/ops/users']) await open(path)
    expect(draw).toHaveBeenCalledTimes(3)
  })

  it('하루가 지난 화면은 주지 않는다', async () => {
    await open()
    await later(24 * 60 * 60_000 + 1)
    shown = '숫자 2'
    expect((await open()).html).toContain('숫자 2')
  })

  it('칸만 바꿔 끼우는 요청에는 묵은 화면을 주지 않는다', async () => {
    await open()
    await later()
    shown = '숫자 2'
    expect((await open('/ops/users', { headers: { 'Cache-Control': 'no-cache' } })).html).toContain('숫자 2')
  })

  it('기억한 화면이 모두 32MB를 넘으면 가장 오래 그리지 않은 것부터 버린다', async () => {
    shown = '가'.repeat(1024 * 1024) // 한 장에 3MB
    for (let i = 0; i <= 10; i++) await open(`/ops/users?i=${i}`)
    draw.mockClear()
    await open('/ops/users?i=1')
    expect(draw).not.toHaveBeenCalled()
    await open('/ops/users?i=0')
    expect(draw).toHaveBeenCalledOnce()
    shown = '가'.repeat(12 * 1024 * 1024) // 혼자서 넘쳐도 막 그린 것은 남는다
    expect(await (await open('/ops/users?i=big')).changed()).toBe(false)
  }, 60_000) // 70MB 를 그려 보는 시험이라 바쁜 컴퓨터에서는 5초를 넘긴다
})

describe('기억하지 않는 것', () => {
  it('돈, 영상 주소, 회원이 쓴 글, 고치는 화면과 JSON 은 열 때마다 새로 그린다', async () => {
    for (const path of ['subscribers', 'sessions', 'advisors', 'challenge-videos', 'challenges', 'challenges/new', 'posters', 'posters/p1', 'acquisition', 'system', 'feedback', 'reading-sessions', 'app-ads', 'blog', 'langfuse/abc', 'app-ads.json', 'latest.json', 'login']) {
      draw.mockClear()
      for (const _ of [1, 2]) expect((await open(`/ops/${path}`)).html).not.toContain('data-ask')
      expect(draw, path).toHaveBeenCalledTimes(2)
    }
  })

  it('보내기(POST)의 답과 화면이 아닌 답은 기억하지 않는다', async () => {
    await open('/ops', { method: 'POST' })
    await open('/ops', { render: async () => new Response(null, { status: 302 }) })
    await open('/ops', { render: async () => new Response('고장', { status: 500, headers: { 'Content-Type': 'text/html' } }) })
    draw.mockClear()
    await open('/ops')
    expect(draw).toHaveBeenCalledOnce()
  })

  it('잊기 전에 시작한 그리기는 잊은 뒤에 끝나도 되살아나지 않는다', async () => {
    let finish = (_: Response) => {}
    const slow = open('/ops', { render: () => new Promise((resolve) => { finish = resolve }) })
    forgetPages()
    finish(page('옛 숫자'))
    const old = await slow
    expect(await old.changed()).toBe(true)
    expect((await open('/ops')).html).toContain('숫자 1')
  })

  it('뒤에서 그리다 실패하면 잊는다. 다음에 열면 까닭이 그대로 보인다', async () => {
    const down = async () => { throw new Error('고장') }
    await open()
    await later()
    const old = await open('/ops/users', { render: down })
    await later(100)
    expect(await old.changed()).toBe(true)
    await expect(open('/ops/users', { render: down })).rejects.toThrow('고장')
  })
})
