/** 연습 한 번(코칭·리딩·챌린지)의 목록과 거기서 세는 수. 세 기능을 쓴 같은 배우는 한 사람이다. */
import { z } from 'astro/zod'
import { addDays, daysBetween, kstDate } from './days'
import { at, list } from './rows'
import { time } from './schema'
import { coreClock, dataOf, type SnapshotLike } from './snapshot'

export const FEATURES = { coaching: '코칭', reading: '리딩', challenge: '챌린지' }
export type Feature = keyof typeof FEATURES

const activity = z.object({
  activity_id: z.string(),
  feature: z.enum(['coaching', 'reading', 'challenge']),
  created_at: time,
  actor: z.string().regex(/\S/),
  signup_at: time,
  signup_d7: z.boolean().optional(),
  platform: z.enum(['앱', '웹']),
  device: z.string(),
  status: z.string(),
  is_team: z.literal(false),
}).refine((row) => row.activity_id.startsWith(`${row.feature}:`) && row.activity_id.length > row.feature.length + 1)
export type Use = z.infer<typeof activity>

/** 이용 기록을 최근 것부터. 모양이 틀린 줄이 하나라도 있으면 틀린 숫자를 보이지 않게 던진다. */
export function readUses(raw: unknown[], asOfMs: number): Use[] {
  const rows = new Map<string, Use>()
  raw.forEach((row: any, index) => {
    // 팀 행, 이미 본 ID, as_of 뒤의 행은 지표에서 제외하는 정상적인 경우다.
    if (row?.is_team === true || rows.has(row?.activity_id) || at(row?.created_at) > asOfMs) return
    const parsed = activity.safeParse(row)
    if (!parsed.success) throw new Error(`activity_rows[${index}] 형식이 잘못됐다`)
    rows.set(parsed.data.activity_id, parsed.data)
  })
  return [...rows.values()].sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at))
}

/** 저장본에서 이용 기록을 꺼낸다. 없으면 코칭만으로 대신 세지 않고 null 이다. */
export function usesOf(snapshot: SnapshotLike): Use[] | null {
  const rows = dataOf(snapshot, 'core')?.activity_rows
  const { asOfMs } = coreClock(snapshot)
  try {
    return Array.isArray(rows) && !Number.isNaN(asOfMs) ? readUses(rows, asOfMs) : null
  } catch (error) {
    console.error('이용 기록을 읽지 못했다', error)
    return null
  }
}

type Span = { from: string; to: string }
export const within = <T extends { created_at: string }>(rows: T[], { from, to }: Span): T[] =>
  rows.filter((row) => { const day = kstDate(row.created_at)!; return day >= from && day <= to })

/** 연습한 배우, 두 번 넘게 연습한 배우, 연습한 횟수. */
export function countUses(rows: Use[] | null) {
  if (!rows) return { actors: null, again: null, uses: null }
  const own = [...Map.groupBy(rows, (row) => row.actor).values()]
  return { actors: own.length, again: own.filter((mine) => mine.length > 1).length, uses: rows.length }
}

/** 날마다 연습한 배우 수. 아무도 안 한 날은 0이다. */
export function dailyActors(rows: Use[], { from, to }: Span): number[] {
  const byDay = Map.groupBy(rows, (row) => kstDate(row.created_at)!)
  return Array.from({ length: daysBetween(from, to) + 1 }, (_, index) => new Set(byDay.get(addDays(from, index))?.map((row) => row.actor)).size)
}

/** 그 기간에 가입한 사람. 가입 원장이 없으면 null 이다. */
export function signupsIn(snapshot: SnapshotLike, span: Span): number | null {
  const rows = dataOf(snapshot, 'core')?.signup_rows
  return Array.isArray(rows) ? within(list(rows).map((row) => ({ created_at: String(row.signup_at) })), span).length : null
}
