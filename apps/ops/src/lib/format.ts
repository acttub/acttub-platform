/** 화면에 쓰는 시각과 숫자의 모양. 시각은 모두 한국 시각이고, 값이 없으면 「—」다. */
const kst = (options: Intl.DateTimeFormatOptions) => {
  const format = new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', hour12: false, ...options })
  return (value: string | null | undefined): string => {
    if (!value) return '—'
    const at = new Date(value)
    return Number.isNaN(at.getTime()) ? value : format.format(at)
  }
}
const date = { month: '2-digit', day: '2-digit' } as const
const clock = { hour: '2-digit', minute: '2-digit' } as const

export const dateTime = kst({ year: 'numeric', ...date, ...clock })
export const when = kst({ ...date, ...clock })
export const whenSecond = kst({ ...date, ...clock, second: '2-digit' })
export const whenYear = kst({ year: '2-digit', ...date, ...clock })
export const day = kst({ year: '2-digit', ...date })
export const num = (value: number): string => value.toLocaleString('ko-KR')
/** 소수 자리를 맞춘 숫자. */
export const fixed = (value: number | null | undefined, digits: number, unit = ''): string => (value == null ? '—' : value.toFixed(digits) + unit)

/** 받은 값을 그대로 적는 칸. 숫자가 아니면 「—」다. */
const known = (text: (value: number) => string) => (value: unknown): string => (typeof value === 'number' ? text(value) : '—')
export const count = known(num)
/** 소수점은 버린다. 광고비에 10원 미만은 읽을 값이 아니다. */
export const won = known((value) => `${num(Math.round(value))}원`)
export const usd = known((value) => `$${value.toFixed(2)}`)

/** 목록 화면의 「표시 개수」. */
export const LIMITS = { '50': '50건', '100': '100건' }

/** 주소에 적힌 값이 고를 수 있는 것이면 그 값, 아니면 기본값. `options` 는 고르는 칸(Select)에 그대로 쓴다. */
export function pick<T extends string>(params: URLSearchParams, name: string, options: Record<T, string>, fallback: NoInfer<T>): T {
  const value = params.get(name)
  return value !== null && Object.hasOwn(options, value) ? value as T : fallback
}
