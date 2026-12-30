import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { elapsed, refreshedUrl, watchSnapshot } from './ops-refresh'

const AT = '2026-09-26T16:00:00+09:00'

/** 스크립트가 만지는 만큼만 흉내 낸 화면. */
function openPage(href: string, requested = false) {
  const root = { dataset: { generatedAt: AT, ...(requested ? { requested: '1' } : {}) } }
  const clock = { textContent: '' }
  const state = { textContent: '' }
  let onVisibility = () => {}
  const page = {
    hidden: false,
    querySelector: (selector: string) => (selector === '[data-generated-at]' ? root : state),
    querySelectorAll: () => [clock],
    addEventListener: (_type: string, listener: () => void) => { onVisibility = listener },
  }
  const location = { href, replace: vi.fn(), reload: vi.fn() }
  vi.stubGlobal('document', page)
  vi.stubGlobal('location', location)
  return { clock, state, location, show: (visible: boolean) => { page.hidden = !visible; onVisibility() } }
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
    const { clock, location } = openPage('https://ops.example.test/ops')
    const fetchLatest = answer(AT)
    fetchLatest.mockRejectedValueOnce(new DOMException('시간 초과', 'TimeoutError'))
    vi.stubGlobal('fetch', fetchLatest)
    watchSnapshot()
    expect(clock.textContent).toBe('5분 전')
    await vi.advanceTimersByTimeAsync(60_000)
    expect(fetchLatest).toHaveBeenCalledTimes(2)
    expect(fetchLatest.mock.calls[0][1].signal).toBeInstanceOf(AbortSignal)
    expect(clock.textContent).toBe('6분 전')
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
    watchSnapshot()
    show(false)
    await vi.advanceTimersByTimeAsync(120_000)
    expect(fetchLatest).not.toHaveBeenCalled()
    show(true); show(false); show(true)
    expect(fetchLatest).toHaveBeenCalledOnce()
    release()
    await vi.advanceTimersByTimeAsync(30_000)
    expect(fetchLatest).toHaveBeenCalledTimes(2)
  })
})

it('refreshedUrl 은 다른 조건을 그대로 둔다', () => {
  expect(refreshedUrl('https://ops.example.test/ops/session-rows?platform=ios&requested=fail')).toBe('https://ops.example.test/ops/session-rows?platform=ios')
})

it('elapsed 는 이틀부터 날짜로 센다', () => {
  expect(elapsed(new Date(Date.now() - 72 * 3_600_000).toISOString())).toBe('3일 전')
  expect(elapsed('모름')).toBe('시각 확인 필요')
})
