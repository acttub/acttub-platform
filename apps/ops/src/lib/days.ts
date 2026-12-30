/** 한국 날짜 계산과 짧은 표기. 날짜는 모두 「2026-09-24」 모양의 글이다. */

export const DAY = 24 * 60 * 60 * 1000
export const KST = 9 * 60 * 60 * 1000

export function kstDate(value: string | number | Date | null | undefined): string | null {
  const time = value === null || value === undefined ? NaN : new Date(value).getTime()
  return Number.isNaN(time) ? null : new Date(time + KST).toISOString().slice(0, 10)
}

export const addDays = (day: string, days: number): string => new Date(Date.parse(day) + days * DAY).toISOString().slice(0, 10)

/** 그 달에서 `months`달 뒤의 1일. */
export const addMonths = (day: string, months: number): string =>
  new Date(Date.UTC(Number(day.slice(0, 4)), Number(day.slice(5, 7)) - 1 + months)).toISOString().slice(0, 10)

export const daysBetween = (from: string, to: string): number => Math.round((Date.parse(to) - Date.parse(from)) / DAY)

/** 「9/24」 */
export const md = (day: string | null | undefined): string => (day ? `${Number(day.slice(5, 7))}/${Number(day.slice(8, 10))}` : '—')

/** 「9/24 목」 */
export const mdWeekday = (day: string): string => `${md(day)} ${'일월화수목금토'[new Date(day).getUTCDay()]}`

/** 「9/24 01:50」 */
export function kstHm(value: string | null | undefined): string {
  const day = kstDate(value)
  return day ? `${md(day)} ${new Date(Date.parse(value!) + KST).toISOString().slice(11, 16)}` : '—'
}

/** 「01:50」 */
export const kstTime = (value: string | false | null | undefined): string => kstHm(value || null).slice(-5)
