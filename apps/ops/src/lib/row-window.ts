/**
 * 긴 목록은 앞(최근)에서 `step` 개씩 늘려 보여 준다. 위의 요약 숫자는 늘 전체로 센다.
 * 더 볼 것이 있으면 다음 묶음까지 보는 주소를 함께 준다. 다른 조건은 그대로 둔다.
 */
export function rowWindow<T>(rows: T[], url: URL, { anchor = '', param = 'rows', step = 100, max = Infinity } = {}) {
  const requested = Number(url.searchParams.get(param))
  const size = Math.min(max, Math.max(step, Number.isFinite(requested) ? Math.ceil(requested / step) * step : step))
  const shown = rows.slice(0, size)
  const params = new URLSearchParams(url.searchParams)
  params.set(param, String(size + step))
  return {
    shown, total: rows.length, nextCount: Math.min(step, rows.length - shown.length),
    moreHref: shown.length < rows.length && size < max ? `${url.pathname}?${params}${anchor}` : null,
  }
}
