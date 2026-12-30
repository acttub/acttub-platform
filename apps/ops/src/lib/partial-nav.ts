/**
 * 필터·보기 단추를 눌러도 화면 전체가 맨 위로 돌아가지 않게 한다(2026-10-18 사용자 요청).
 *
 * - `data-partial` 이 붙은 칸(id 가 있어야 한다) 안의 링크·GET 폼은 페이지를 넘기지 않는다. 같은 주소를 뒤에서 받아 그 칸만 바꿔
 *   끼우고 주소창의 조건만 바꾼다. 받지 못하면 페이지를 넘긴다.
 * - 그 밖의 같은 화면 안 조건 바꾸기(목록 필터 등)는 페이지를 새로 받되 보던 자리로 돌아온다. 링크에 #칸 이 있으면(상세 열기 등)
 *   그 칸으로 가는 원래 동작을 그대로 둔다.
 * - 다른 화면, 새 탭, 내려받기, POST 폼(다시 수집·로그아웃)은 건드리지 않는다.
 */
const SCROLL_KEY = 'ops-scroll'

function remember(): void {
  try { sessionStorage.setItem(SCROLL_KEY, JSON.stringify({ path: location.pathname, y: Math.max(0, Math.round(scrollY)) })) } catch {}
}

function restore(): void {
  let saved: { path: string; y: number } | null = null
  try {
    const text = sessionStorage.getItem(SCROLL_KEY)
    sessionStorage.removeItem(SCROLL_KEY)
    saved = JSON.parse(text ?? 'null')
  } catch {}
  if (saved?.path !== location.pathname || location.hash) return
  const { y } = saved
  // 화면 기본값이 부드러운 스크롤이라 바로 옮기고, 영상·그림이 늦게 들어와 높이가 바뀌면 한 번 더 맞춘다.
  // 그사이 사람이 직접 스크롤했으면 건드리지 않는다.
  const jump = () => scrollTo({ top: y, behavior: 'instant' })
  let touched = false
  for (const type of ['wheel', 'touchstart', 'keydown', 'mousedown']) addEventListener(type, () => { touched = true }, { once: true, passive: true })
  const again = () => { if (!touched && Math.abs(scrollY - y) > 40) jump() }
  jump()
  addEventListener('load', again, { once: true })
  setTimeout(again, 800)
}

/**
 * 칸 안 링크는 그 칸이 그려질 때의 주소로 만들어져 있다. 그사이 다른 칸이 바꾼 조건을 덮어쓰지 않도록, 링크가 「그 칸이 그려진
 * 주소」에서 바꾼 조건만 지금 주소에 얹는다.
 */
export function applyLinkChange(current: URL, renderedSearch: string, target: URL): URL {
  const rendered = new URLSearchParams(renderedSearch)
  const next = new URL(current)
  for (const key of new Set([...rendered.keys(), ...target.searchParams.keys()])) {
    const values = target.searchParams.getAll(key)
    if (values.join('\0') === rendered.getAll(key).join('\0')) continue
    next.searchParams.delete(key)
    for (const value of values) next.searchParams.append(key, value)
  }
  next.hash = target.hash
  return next
}

export function watchPartialNav(): void {
  // 크롬이 미리 그려 둔 화면이면 사람이 열 때 돌아간다. 보던 자리는 링크를 누를 때 적히므로 그 전에는 아직 없다.
  if ((document as { prerendering?: boolean }).prerendering) document.addEventListener('prerenderingchange', restore, { once: true })
  else restore()
  const firstSearch = location.search
  /** 화면에 실제로 그려진 조건. 뒤로 가기로 조건이 달라지면 새로 받는다(#칸 이동만은 그대로). */
  let shownSearch = firstSearch

  async function swap(url: URL, box: HTMLElement): Promise<void> {
    box.setAttribute('aria-busy', 'true')
    box.classList.add('partial-loading')
    try {
      const response = await fetch(url, { cache: 'no-store' })
      // 로그인이 풀려 다른 화면으로 넘어갔으면 그 주소에는 이 칸이 없다.
      const next = response.ok && new DOMParser().parseFromString(await response.text(), 'text/html').getElementById(box.id)
      if (!next) throw new Error('이 칸을 받지 못했다')
      // 그냥 옮겨 오면 안에 든 script 가 돌지 않는다. 이렇게 만든 것은 붙일 때 돈다.
      const fresh = document.createRange().createContextualFragment(next.outerHTML).firstElementChild as HTMLElement
      fresh.dataset.renderedSearch = shownSearch = url.search
      box.replaceWith(fresh)
      history.pushState(null, '', url.pathname + url.search + location.hash)
      document.dispatchEvent(new Event('ops:partial'))
    } catch {
      remember()
      location.href = url.href
    }
  }

  /** 같은 화면에서 조건만 바꾸는 이동이면 칸만 바꾸거나 보던 자리를 적어 둔다. */
  function move(event: Event, from: Element, url: URL): void {
    if (url.origin !== location.origin || url.pathname !== location.pathname) return
    const box = from.closest<HTMLElement>('[data-partial]')
    if (box) {
      event.preventDefault()
      void swap(from.matches('form') ? url : applyLinkChange(new URL(location.href), box.dataset.renderedSearch ?? firstSearch, url), box)
    } else if (!url.hash) remember()
  }

  document.addEventListener('click', (event) => {
    const link = (event.target as Element).closest<HTMLAnchorElement>('a[href]')
    const { button, metaKey, ctrlKey, shiftKey, altKey, defaultPrevented } = event
    if (!link || button || metaKey || ctrlKey || shiftKey || altKey || defaultPrevented) return
    if (!['', '_self'].includes(link.target) || link.hasAttribute('download')) return
    const url = new URL(link.href)
    if (url.search !== location.search) move(event, link, url)
  })
  document.addEventListener('submit', (event) => {
    const form = event.target as HTMLFormElement
    if (event.defaultPrevented || form.method !== 'get') return
    const url = new URL(form.getAttribute('action') || location.href, location.href)
    url.search = String(new URLSearchParams([...new FormData(form, event.submitter)] as [string, string][]))
    move(event, form, url)
  })
  // 뒤로 가기는 그 주소를 새로 받는다(칸만 바꿨던 기록도 같은 화면이 나온다).
  addEventListener('popstate', () => {
    if (location.search === shownSearch) return
    remember()
    location.reload()
  })
}
