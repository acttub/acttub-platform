/** 목록은 50줄씩 본다. 주소의 page 는 1부터다. */
export const PAGE_SIZE = 50
export function paged<Row>(rows: Row[], params: URLSearchParams) {
  const pages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE))
  const page = Math.min(pages, Math.max(1, Math.trunc(Number(params.get('page'))) || 1))
  const from = (page - 1) * PAGE_SIZE
  return { rows: rows.slice(from, from + PAGE_SIZE), page, pages, from: from + 1, to: Math.min(rows.length, from + PAGE_SIZE), total: rows.length }
}
export type Paged = Omit<ReturnType<typeof paged>, 'rows'>

/** 지금 주소에서 조건 몇 개만 바꾼 주소. 빈 값은 지운다. 조건이 바뀌면 첫 쪽부터 본다. */
export function withParams(url: URL, change: Record<string, string | number | null>): string {
  const params = new URLSearchParams(url.search)
  for (const [name, value] of Object.entries({ page: null, ...change })) value ? params.set(name, String(value)) : params.delete(name)
  return url.pathname + (params.size ? `?${params}` : '')
}
