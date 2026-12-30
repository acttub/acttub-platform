/** 한국 날짜 계산과 짧은 표기. */

export const DAY = 24 * 60 * 60 * 1000
export const KST = 9 * 60 * 60 * 1000

export function kstDate(value: string | number | Date | null | undefined): string | null {
  if (value === null || value === undefined) return null
  const time = new Date(value).getTime()
  if (Number.isNaN(time)) return null
  return new Date(time + KST).toISOString().slice(0, 10)
}

export function addDays(day: string, days: number): string {
  const date = new Date(`${day}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + days)
  return date.toISOString().slice(0, 10)
}

export function daysBetween(from: string, to: string): number {
  return Math.round((new Date(`${to}T00:00:00Z`).getTime() - new Date(`${from}T00:00:00Z`).getTime()) / DAY)
}

export function md(day: string | null | undefined): string {
  if (!day) return '—'
  const [, m, d] = day.split('-')
  return `${Number(m)}/${Number(d)}`
}

export function kstHm(value: string | null | undefined): string {
  if (!value) return '—'
  const time = new Date(value).getTime()
  if (Number.isNaN(time)) return '—'
  const iso = new Date(time + KST).toISOString()
  return `${Number(iso.slice(5, 7))}/${Number(iso.slice(8, 10))} ${iso.slice(11, 16)}`
}
