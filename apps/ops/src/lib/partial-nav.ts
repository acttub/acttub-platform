/**
 * 필터·보기 버튼을 눌러도 화면 전체가 맨 위로 리셋되지 않게 한다 (2026-10-18 사용자 요청).
 *
 * - `data-partial` 이 붙은 칸 안의 링크·GET 폼은 페이지를 넘기지 않는다. 같은 주소를 뒤에서 받아
 *   그 칸(같은 id)만 바꿔 끼우고, 주소창 조건만 바꾼다. 받기에 실패하면 예전처럼 페이지를 넘긴다.
 * - 그 밖의 같은 화면 안 조건 바꾸기(목록 필터 등)는 예전처럼 페이지를 새로 받되, 보던 스크롤 위치로
 *   돌아온다. 링크에 #칸 이 있으면(상세 열기 등) 그 칸으로 가는 원래 동작을 그대로 둔다.
 * - POST 폼(다시 수집·로그아웃 등 실행 버튼)은 건드리지 않는다.
 */

export const SCROLL_KEY = 'ops-scroll'

export type ClickLike = {
  button: number
  metaKey: boolean
  ctrlKey: boolean
  shiftKey: boolean
  altKey: boolean
  defaultPrevented: boolean
}

/** 같은 화면에서 조건만 바꾸는 이동인가 (다른 화면·새 창·다운로드는 아니다). */
export function isSamePageQuery(target: URL, current: URL): boolean {
  return target.origin === current.origin && target.pathname === current.pathname
}

/** 새 탭·다운로드·수정키가 붙은 클릭은 브라우저 기본 동작에 맡긴다. */
export function isPlainClick(event: ClickLike, link: { target?: string; hasDownload?: boolean }): boolean {
  if (event.defaultPrevented || event.button !== 0) return false
  if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return false
  if (link.target && link.target !== '_self') return false
  if (link.hasDownload) return false
  return true
}

/** GET 폼이 보낼 주소. action 의 #칸 은 유지한다. */
export function formUrl(action: string, base: string, entries: Iterable<[string, string]>): URL {
  const url = new URL(action || base, base)
  const params = new URLSearchParams()
  for (const [key, value] of entries) params.append(key, value)
  url.search = params.toString()
  return url
}

export type SavedScroll = { path: string; y: number }

export function encodeScroll(path: string, y: number): string {
  return JSON.stringify({ path, y: Math.max(0, Math.round(y)) })
}

/** 저장해 둔 스크롤이 지금 화면 것이면 그 위치를, 아니면 null. #칸 으로 온 경우는 원래 동작을 둔다. */
export function scrollToRestore(raw: string | null, current: URL): number | null {
  if (!raw || current.hash) return null
  try {
    const saved = JSON.parse(raw) as Partial<SavedScroll>
    if (saved.path !== current.pathname || typeof saved.y !== 'number' || !Number.isFinite(saved.y)) return null
    return saved.y
  } catch {
    return null
  }
}

/**
 * 칸 안 링크는 그 칸이 그려질 때의 주소로 만들어져 있다. 그사이 다른 칸이 바꾼 조건을 덮어쓰지 않도록
 * 링크가 "그 칸이 그려진 주소"에서 바꾼 조건만 지금 주소에 얹는다.
 */
export function applyLinkChange(current: URL, renderedSearch: string, target: URL): URL {
  const rendered = new URLSearchParams(renderedSearch)
  const next = new URL(current.href)
  for (const key of new Set([...rendered.keys(), ...target.searchParams.keys()])) {
    const before = rendered.getAll(key).join('\u0000')
    const after = target.searchParams.getAll(key)
    if (before === after.join('\u0000')) continue
    next.searchParams.delete(key)
    for (const value of after) next.searchParams.append(key, value)
  }
  next.hash = target.hash
  return next
}
