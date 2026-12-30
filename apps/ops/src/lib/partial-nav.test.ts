// @vitest-environment jsdom
// @vitest-environment-options { "url": "https://ops.example.test/ops/users?g_metric=actors" }
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { applyLinkChange, watchPartialNav } from './partial-nav'

const PAGE = `
  <section id="grouped" data-partial><a id="metric" href="/ops/users?g_metric=sessions#grouped">횟수</a><a id="same" href="/ops/users?g_metric=actors#grouped">배우</a></section>
  <section id="retention" data-partial>
    <a id="by" href="/ops/users?g_metric=actors&c_by=coaching#retention"><b>코칭</b></a>
    <form id="filter" action="/ops/users#retention"><input name="g_metric" value="actors"><input name="c_unit" value="day"><button name="go" value="1">조회</button></form>
  </section>
  <a id="list" href="?limit=50">50건</a><a id="detail" href="?limit=50#detail">상세</a><a id="here" href="?g_metric=actors#top">위로</a>
  <a id="other" href="/ops/sessions?session=1">세션</a><a id="away" href="https://example.com/ops/users?a=1">바깥</a>
  <a id="tab" href="?limit=50" target="_blank">새 탭</a><a id="save" href="?limit=50" download>내려받기</a>
  <form id="search"><input name="q" value="배우"></form><form id="send" method="post"><input name="action" value="logout"></form>`

const saved = () => sessionStorage.getItem('ops-scroll')
const get = (id: string) => document.getElementById(id)!
/** 누르고, 우리가 가로챘는지 준다. 가로채지 않았으면 브라우저가 하던 대로 넘어간다. */
const press = (id: string, how: MouseEventInit = {}) => {
  const event = new MouseEvent('click', { bubbles: true, cancelable: true, ...how })
  // jsdom 은 다른 주소로 넘어가지 못하므로, 다 본 뒤에 막는다.
  let taken = false
  addEventListener('click', (seen) => { taken = seen.defaultPrevented; seen.preventDefault() }, { once: true })
  get(id).dispatchEvent(event)
  return taken
}

describe('같은 화면의 조건 바꾸기', () => {
  let stop: AbortController
  beforeEach(() => {
    // 문서에 붙인 듣는 이를 시험마다 떼어 낸다.
    stop = new AbortController()
    for (const target of [document, window]) {
      const listen = target.addEventListener.bind(target)
      vi.spyOn(target, 'addEventListener').mockImplementation(((type: string, listener: never, options?: object) => listen(type, listener, { ...options, signal: stop.signal })) as never)
    }
    history.replaceState(null, '', '/ops/users?g_metric=actors')
    sessionStorage.clear()
    document.body.innerHTML = PAGE
    vi.stubGlobal('scrollTo', vi.fn())
    vi.stubGlobal('scrollY', 812.4)
    watchPartialNav()
  })
  afterEach(() => { stop.abort(); vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals() })

  const answer = (body: string, init?: ResponseInit) => {
    const api = vi.fn(async (_url: URL) => new Response(body, init))
    vi.stubGlobal('fetch', api)
    return api
  }

  it('칸 안의 링크는 그 칸만 바꿔 끼우고 주소의 조건만 바꾼다', async () => {
    history.replaceState(null, '', '#grouped')
    const api = answer('<section id="retention" data-partial>새 칸</section>')
    const drawn = vi.fn()
    document.addEventListener('ops:partial', drawn)
    const [grouped, old, steps] = [get('grouped'), get('retention'), history.length]
    expect(press('by')).toBe(true)
    expect([old.getAttribute('aria-busy'), old.className]).toEqual(['true', 'partial-loading'])
    await vi.waitFor(() => expect(get('retention').textContent).toBe('새 칸'))
    expect(api).toHaveBeenCalledExactlyOnceWith(new URL('https://ops.example.test/ops/users?g_metric=actors&c_by=coaching#retention'), { cache: 'no-store' })
    expect(location.href).toBe('https://ops.example.test/ops/users?g_metric=actors&c_by=coaching#grouped')
    expect([get('grouped'), drawn.mock.calls.length, saved(), history.length]).toEqual([grouped, 1, null, steps + 1])
  })

  const shown = (search: string) => vi.waitFor(() => expect(location.search).toBe(search))

  it('칸 안의 링크는 그 칸을 그린 뒤 다른 칸이 바꾼 조건을 되돌리지 않는다', async () => {
    answer('<section id="grouped" data-partial></section><section id="retention" data-partial><a id="off" href="/ops/users?g_metric=sessions#retention">방문</a></section>')
    press('metric')
    await shown('?g_metric=sessions')
    press('by') // 처음 주소(g_metric=actors)로 만든 링크다
    await shown('?g_metric=sessions&c_by=coaching')
    press('off') // 바꿔 끼운 칸은 그때의 주소로 만든 링크를 싣고 온다
    await shown('?g_metric=sessions')
  })

  it('칸 안의 GET 폼은 적힌 값과 누른 단추로 조건을 새로 만든다', async () => {
    answer('<section id="grouped" data-partial></section><section id="retention" data-partial></section>')
    press('metric')
    await shown('?g_metric=sessions')
    get('filter').querySelector('button')!.click()
    await shown('?g_metric=actors&c_unit=day&go=1')
  })

  it('칸을 못 받으면 페이지를 넘기고, 보던 자리를 적어 둔다', async () => {
    for (const [body, status] of [['<p>로그인</p>', 200], ['<section id="retention" data-partial></section>', 500]] as const) {
      answer(body, { status })
      const page = new URL(location.href)
      vi.stubGlobal('location', page)
      sessionStorage.clear()
      press('by')
      await vi.waitFor(() => expect(page.search).toBe('?g_metric=actors&c_by=coaching'))
      expect(saved()).toBe('{"path":"/ops/users","y":812}')
      vi.stubGlobal('location', window.document.location)
    }
  })

  it('다시 열리면 같은 화면이고 #칸 이 없을 때만 보던 자리로 돌아간다', () => {
    vi.useFakeTimers()
    const reopen = (href: string, scroll: string, y = 0) => {
      vi.stubGlobal('scrollY', y)
      history.replaceState(null, '', href)
      sessionStorage.setItem('ops-scroll', scroll)
      vi.mocked(scrollTo).mockClear()
      watchPartialNav()
      expect(saved()).toBeNull()
      return vi.mocked(scrollTo).mock.calls
    }
    const kept = '{"path":"/ops/users","y":300}'
    expect(reopen('/ops/users?c_by=coaching', kept)).toEqual([[{ top: 300, behavior: 'instant' }]])
    // 그림이 늦게 들어와 자리가 밀렸으면 다시 맞춘다.
    dispatchEvent(new Event('load'))
    expect(scrollTo).toHaveBeenCalledTimes(2)
    vi.advanceTimersByTime(800)
    expect(scrollTo).toHaveBeenCalledTimes(3)
    // 조금만 밀렸거나 사람이 직접 움직였으면 그대로 둔다.
    for (const [y, moved] of [[330, 'none'], [0, 'wheel'], [0, 'keydown']] as const) {
      reopen('/ops/users', kept, y)
      dispatchEvent(new Event(moved))
      dispatchEvent(new Event('load'))
      vi.advanceTimersByTime(800)
      expect(scrollTo, moved).toHaveBeenCalledOnce()
    }
    for (const [href, scroll] of [['/ops/users#retention', kept], ['/ops/sessions', kept], ['/ops/users', 'not json']]) expect(reopen(href, scroll), href).toEqual([])
  })

  it('크롬이 미리 그려 둔 화면은 사람이 열 때 보던 자리로 돌아간다', () => {
    Object.defineProperty(document, 'prerendering', { value: true, configurable: true })
    watchPartialNav()
    // 자리는 링크를 누를 때, 곧 다음 화면을 다 그려 둔 뒤에 적힌다.
    sessionStorage.setItem('ops-scroll', '{"path":"/ops/users","y":300}')
    expect(scrollTo).not.toHaveBeenCalled()
    Reflect.deleteProperty(document, 'prerendering')
    document.dispatchEvent(new Event('prerenderingchange'))
    expect(vi.mocked(scrollTo).mock.calls).toEqual([[{ top: 300, behavior: 'instant' }]])
  })

  it('뒤로 가서 조건이 달라지면 그 주소를 새로 받는다', async () => {
    answer('<section id="retention" data-partial></section>')
    press('by')
    await shown('?g_metric=actors&c_by=coaching')
    const page = Object.assign(new URL(location.href), { reload: vi.fn() })
    vi.stubGlobal('location', page)
    dispatchEvent(new Event('popstate')) // 지금 보이는 조건이다
    expect(page.reload).not.toHaveBeenCalled()
    page.search = '?g_metric=actors'
    dispatchEvent(new Event('popstate'))
    expect([page.reload.mock.calls.length, saved()]).toEqual([1, '{"path":"/ops/users","y":812}'])
  })

  it('칸 밖에서는 넘어가게 두고 보던 자리를 적는다. #칸 으로 가면 적지 않는다', () => {
    for (const [id, scroll] of [['list', '{"path":"/ops/users","y":812}'], ['detail', null], ['here', null]] as const) {
      sessionStorage.clear()
      expect(press(id), id).toBe(false)
      expect(saved(), id).toBe(scroll)
    }
    addEventListener('submit', (event) => { expect(event.defaultPrevented).toBe(false); event.preventDefault() }, { once: true })
    ;(get('search') as HTMLFormElement).requestSubmit()
    expect(saved()).toBe('{"path":"/ops/users","y":812}')
  })

  it('다른 화면·새 탭·수정키·내려받기·POST 폼과 지금 고른 조건은 건드리지 않는다', () => {
    expect(press('same')).toBe(false)
    for (const id of ['other', 'away', 'tab', 'save']) expect([press(id), saved()], id).toEqual([false, null])
    for (const how of [{ metaKey: true }, { ctrlKey: true }, { shiftKey: true }, { altKey: true }, { button: 1 }]) expect([press('by', how), press('list', how), saved()]).toEqual([false, false, null])
    get('by').addEventListener('click', (event) => event.preventDefault(), { once: true })
    answer('')
    press('by')
    get('filter').addEventListener('submit', (event) => event.preventDefault(), { once: true })
    ;(get('filter') as HTMLFormElement).requestSubmit()
    expect(fetch).not.toHaveBeenCalled()
    addEventListener('submit', (event) => event.preventDefault(), { once: true })
    ;(get('send') as HTMLFormElement).requestSubmit()
    expect(saved()).toBeNull()
  })
})

it('칸 링크는 다른 칸이 바꾼 조건을 지우거나 되돌리지 않는다', () => {
  const change = (current: string, rendered: string, link: string) => applyLinkChange(new URL(`https://ops.acttub.com/ops/users${current}`), rendered, new URL(`https://ops.acttub.com/ops/users${link}`)).search
  expect(change('?g_metric=sessions', '', '?c_by=coaching#retention')).toBe('?g_metric=sessions&c_by=coaching')
  expect(change('?g_metric=sessions', '?g_metric=actors', '?g_metric=actors&c_by=coaching#retention')).toBe('?g_metric=sessions&c_by=coaching')
  expect(change('?g_metric=sessions&c_by=coaching', '?g_metric=sessions&c_by=coaching', '?g_metric=sessions')).toBe('?g_metric=sessions')
})
