import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { elapsed, refreshedUrl, reopenIfRedrawn, watchSnapshot } from './ops-refresh'

const AT = '2026-09-26T16:00:00+09:00'

/** 스크립트가 만지는 만큼만 흉내 낸 화면. */
function openPage(href: string, requested = false) {
  const root = { dataset: { generatedAt: AT, ...(requested ? { requested: '1' } : {}) } }
  const clock = { textContent: '' }
  const state = { textContent: '' }
  let onVisibility = () => {}
  const page = {
    hidden: false,
    body: { dataset: {} as { ask?: string } },
    querySelector: (selector: string) => (selector === '[data-generated-at]' ? root : state),
    querySelectorAll: () => [clock],
    addEventListener: (_type: string, listener: () => void) => { onVisibility = listener },
  }
  const location = { href, replace: vi.fn(), reload: vi.fn() }
  vi.stubGlobal('document', page)
  vi.stubGlobal('location', location)
  return { clock, state, location, body: page.body, show: (visible: boolean) => { page.hidden = !visible; onVisibility() } }
}
const answer = (generated_at: string) => vi.fn(async (_url: string, _init: RequestInit) => new Response(JSON.stringify({ generated_at })))

describe('새 스냅샷 확인', () => {
  beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date('2026-09-26T16:05:00+09:00')) })
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals() })

  it('바뀌면 고른 조건과 칸 위치는 지키고 요청 표시만 지워 다시 연다', async () => {
    const { location } = openPage('https://ops.example.test/ops?unit=week&requested=1#trend', true)
    vi.stubGlobal('fetch', answer('새 시각'))
    watchSnapshot()
    await vi.advanceTimersByTimeAsync(5_000)
    expect(location.replace).toHaveBeenCalledWith('https://ops.example.test/ops?unit=week#trend')
  })

  it('지울 표시가 없으면 새로고침한다', async () => {
    const { location } = openPage('https://ops.example.test/ops/users?by=visit#retention')
    vi.stubGlobal('fetch', answer('새 시각'))
    watchSnapshot()
    await vi.advanceTimersByTimeAsync(30_000)
    expect(location.reload).toHaveBeenCalledOnce()
    expect(location.replace).not.toHaveBeenCalled()
  })

  it('안 바뀌었거나 실패해도 경과 시간을 고치고 계속 묻는다', async () => {
    const { clock, state, location } = openPage('https://ops.example.test/ops')
    const fetchLatest = answer(AT)
    fetchLatest.mockRejectedValueOnce(new DOMException('시간 초과', 'TimeoutError'))
    vi.stubGlobal('fetch', fetchLatest)
    watchSnapshot()
    expect(clock.textContent).toBe('5분 전')
    await vi.advanceTimersByTimeAsync(60_000)
    expect(fetchLatest).toHaveBeenCalledTimes(2)
    expect(fetchLatest.mock.calls[0][1].signal).toBeInstanceOf(AbortSignal)
    expect([clock.textContent, state.textContent]).toEqual(['6분 전', ''])
    expect(location.reload).not.toHaveBeenCalled()
  })

  it('수집을 요청하고 90초가 지나도 그대로면 알린다', async () => {
    const { state } = openPage('https://ops.example.test/ops?requested=1', true)
    vi.stubGlobal('fetch', answer(AT))
    watchSnapshot()
    await vi.advanceTimersByTimeAsync(85_000)
    expect(state.textContent).toBe('')
    await vi.advanceTimersByTimeAsync(5_000)
    expect(state.textContent).toBe('수집 서버가 응답하지 않는다')
  })

  it('탭을 숨기면 멈추고, 돌아오면 바로 한 번만 묻는다', async () => {
    const { show } = openPage('https://ops.example.test/ops')
    let release = () => {}
    const fetchLatest = vi.fn(() => new Promise<Response>((resolve) => { release = () => resolve(new Response(JSON.stringify({ generated_at: AT }))) }))
    vi.stubGlobal('fetch', fetchLatest)
    show(false) // 뒤쪽 탭으로 연 화면이다
    watchSnapshot()
    await vi.advanceTimersByTimeAsync(120_000)
    expect(fetchLatest).not.toHaveBeenCalled()
    show(true); show(false); show(true)
    expect(fetchLatest).toHaveBeenCalledOnce()
    release()
    await vi.advanceTimersByTimeAsync(30_000)
    expect(fetchLatest).toHaveBeenCalledTimes(2)
    release()
    await vi.advanceTimersByTimeAsync(0)
    show(false)
    await vi.advanceTimersByTimeAsync(120_000)
    expect(fetchLatest).toHaveBeenCalledTimes(2)
  })
})

describe('기억해 둔 화면이 먼저 왔을 때', () => {
  beforeEach(() => { vi.useFakeTimers(); vi.setSystemTime(new Date('2026-09-26T17:00:00+09:00')) })
  afterEach(() => { vi.useRealTimers(); vi.unstubAllGlobals() })
  const opened = (ask?: string) => {
    const page = openPage('https://ops.example.test/ops/uploads')
    if (ask) page.body.dataset.ask = ask
    return page
  }

  it('적힌 주소로 묻고, 새로 그린 것이 있을 때만 다시 연다. 「5분 전」은 묻기 전에 맞춘다', async () => {
    for (const changed of [true, false]) {
      const { clock, location } = opened('/ops/latest.json?page=x&drawn=y')
      const ask = vi.fn(async (_url: string) => { expect(clock.textContent).toBe('1시간 전'); return Response.json({ changed }) })
      vi.stubGlobal('fetch', ask)
      await reopenIfRedrawn()
      expect(ask.mock.calls[0][0]).toBe('/ops/latest.json?page=x&drawn=y')
      expect(location.reload).toHaveBeenCalledTimes(changed ? 1 : 0)
    }
  })

  it('크롬이 미리 그려 둔 화면은 사람이 열 때 묻는다', async () => {
    const ask = vi.fn(async () => Response.json({ changed: true }))
    vi.stubGlobal('fetch', ask)
    const { location } = opened('/ops/latest.json?page=x&drawn=y')
    let open = () => {}
    Object.assign(document, { prerendering: true, addEventListener: (type: string, listener: () => void) => { if (type === 'prerenderingchange') open = listener } })
    const done = reopenIfRedrawn()
    await vi.advanceTimersByTimeAsync(10_000)
    expect(ask).not.toHaveBeenCalled()
    open()
    await done
    expect(location.reload).toHaveBeenCalledOnce()
  })

  it('기억하지 않는 화면은 묻지 않고, 답이 이상하면 다시 열지 않는다', async () => {
    const ask = vi.fn(async () => new Response(null, { status: 502 }))
    vi.stubGlobal('fetch', ask)
    opened()
    await reopenIfRedrawn()
    expect(ask).not.toHaveBeenCalled()
    const { location } = opened('/ops/latest.json?page=x&drawn=y')
    await reopenIfRedrawn()
    expect(location.reload).not.toHaveBeenCalled()
  })
})

it('refreshedUrl 은 다른 조건을 그대로 둔다', () => {
  expect(refreshedUrl('https://ops.example.test/ops/session-rows?platform=ios&requested=fail')).toBe('https://ops.example.test/ops/session-rows?platform=ios')
})

it('elapsed 는 한 시간까지 분으로, 이틀까지 시간으로, 그 뒤는 날짜로 센다', () => {
  const ago = (minutes: number) => elapsed(new Date(Date.now() - minutes * 60_000 - 1).toISOString())
  expect([-9, 0, 1, 59, 60, 47 * 60, 48 * 60, 72 * 60].map(ago)).toEqual(['방금', '방금', '1분 전', '59분 전', '1시간 전', '47시간 전', '2일 전', '3일 전'])
  expect(elapsed('모름')).toBe('시각 확인 필요')
})
