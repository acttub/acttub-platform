/** 운영 API 와 수집본이 준 줄 목록을 읽고 더하고 늘어놓는 도우미. 모양이 틀린 줄과 값은 여기서 걸러진다. */
import { num, pct } from './snapshot'

export type Row = Record<string, any>

export const list = (value: unknown): Row[] => (Array.isArray(value) ? value.filter((row) => row && typeof row === 'object') : [])
export const text = (value: unknown): string | null => (typeof value === 'string' && value.trim()) || null
/** 시각 글을 밀리초로. 못 읽으면 NaN 이라 어떤 비교도 참이 되지 않는다. */
export const at = (value: unknown): number => Date.parse(text(value) ?? '')

export const sum = (values: number[]): number => values.reduce((total, value) => total + value, 0)
/** 늘어놓았을 때 가운데 있는 값. 하나도 없으면 null 이다. */
export const median = (values: number[]): number | null => values.toSorted((a, b) => a - b)[Math.floor((values.length - 1) / 2)] ?? null
/** 아는 값만 더한다. 하나도 모르면 0 이 아니라 null 이다. */
export function sumKnown(values: unknown[]): number | null {
  const known = values.map(num).filter((value) => value !== null)
  return known.length ? sum(known) : null
}
/** 모두 알 때만 더한다. 하나라도 모르면 합계도 null 이다. */
export function sumComplete(values: unknown[]): number | null {
  const numbers = values.map(num)
  return numbers.includes(null) ? null : sum(numbers as number[])
}

/** 같은 값이 몇 번 나오는지 많은 순으로. 수가 같으면 먼저 나온 것이 앞이다. */
export const countEach = (values: string[]): [value: string, count: number][] =>
  [...Map.groupBy(values, (value) => value)].map(([value, same]): [string, number] => [value, same.length]).sort((a, b) => b[1] - a[1])

/** 전체에서 차지하는 비율 글. 셀 수 없으면 「—」다. */
export function share(part: number | null | undefined, whole: number | null | undefined): string {
  const value = pct(part, whole)
  return value === null ? '—' : `${value}%`
}

/** 앞 기준이 같으면 다음 기준으로 넘어가는 비교. 숫자는 작은 순(큰 순은 음수로 준다), 글자는 가나다순이다. */
export const by = <T>(...keys: ((row: T) => number | string)[]) => (a: T, b: T): number => {
  for (const key of keys) {
    const [x, y] = [key(a), key(b)]
    const order = typeof x === 'number' ? x - Number(y) : x.localeCompare(String(y), 'ko')
    if (order) return order
  }
  return 0
}
