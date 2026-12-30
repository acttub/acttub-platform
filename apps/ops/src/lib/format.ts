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

export const when = kst({ ...date, ...clock })
export const whenYear = kst({ year: '2-digit', ...date, ...clock })
export const day = kst({ year: '2-digit', ...date })
export const num = (value: number): string => value.toLocaleString('ko-KR')

/** 목록 화면의 「표시 개수」. */
export const LIMITS = { '50': '50건', '100': '100건' }

/** 주소에 적힌 값이 고를 수 있는 것이면 그 값, 아니면 기본값. `options` 는 고르는 칸(Select)에 그대로 쓴다. */
export function pick<T extends string>(params: URLSearchParams, name: string, options: Record<T, string>, fallback: NoInfer<T>): T {
  const value = params.get(name)
  return value !== null && Object.hasOwn(options, value) ? value as T : fallback
}

const isoDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' })
/** 시각이 속한 한국 날짜(YYYY-MM-DD). 못 읽으면 빈 값. */
export function kstDate(value: string | number): string {
  const at = new Date(value)
  return Number.isNaN(at.getTime()) ? '' : isoDate.format(at)
}
