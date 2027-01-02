/** 화면에 쓰는 숫자의 모양과 주소에서 고르는 값. 값이 없으면 「—」다. */
export const num = (value: number): string => value.toLocaleString('ko-KR')
/** 소수 자리를 맞춘 숫자. */
export const fixed = (value: number | null | undefined, digits: number, unit = ''): string => (value == null ? '—' : value.toFixed(digits) + unit)
/** 소수점은 버린다. 광고비에 10원 미만은 읽을 값이 아니다. */
export const won = (value: unknown): string => (typeof value === 'number' ? `${num(Math.round(value))}원` : '—')

/** 주소에 적힌 값이 고를 수 있는 것이면 그 값, 아니면 기본값. */
export function pick<T extends string>(params: URLSearchParams, name: string, options: Record<T, string>, fallback: NoInfer<T>): T {
  const value = params.get(name)
  return value !== null && Object.hasOwn(options, value) ? value as T : fallback
}
