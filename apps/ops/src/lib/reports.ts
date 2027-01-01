/** 챌린지 쪽 신고(참여작·댓글·챌린지). 한 대상에 온 신고는 한 줄로 묶어 보고, 정할 때도 함께 정한다. */
import { z } from 'astro/zod'
import { api } from './admin-route'
import { count, id, time } from './schema'
import { at, by } from './rows'

const DAY = 24 * 60 * 60_000
const words = z.string().nullable()
const report = z.object({
  id, target_type: z.enum(['entry', 'comment', 'challenge']), target_id: id, reason: z.string(), note: words, status: z.string(), resolution: words,
  reviewed_by: words, reviewed_at: time.nullable(), resolution_note: words, target_version: z.int(), current_version: z.int().nullable(),
  reported_text: words, current_text: words, target_state: z.string(), open_reports: count, created_at: time, first_check_due: time, resolve_due: time,
})
export type Report = z.infer<typeof report>
const page = z.object({ reports: z.array(report), next_cursor: z.string().nullable() })

export const TARGETS = { entry: '참여작', comment: '댓글', challenge: '챌린지' }

const call = api('신고', { report_not_found: '이 신고가 없어요. 목록을 다시 불러와 주세요.', report_already_reviewed: '이미 정한 신고예요. 목록을 다시 불러와 주세요.' })
/** 한 번에 50개씩 온다. 팀이 다룰 만큼만 이어 읽는다. */
const PAGES = 4
export async function readReports(status: 'received' | 'reviewed'): Promise<{ reports: Report[]; more: boolean }> {
  const reports: Report[] = []
  let cursor: string | undefined
  for (let turn = 0; turn < PAGES; turn++) {
    const next = await call('/reports', page, { query: { status, cursor }, timeoutMs: 5_000 })
    reports.push(...next.reports)
    if (!next.next_cursor) return { reports, more: false }
    cursor = next.next_cursor
  }
  return { reports, more: true }
}

export type Case = {
  key: string
  /** 먼저 온 것부터. 첫 신고가 기한을 정한다. */
  reports: Report[]
  first: Report
  people: number
  due: { ms: number; checked: boolean }
}
/** 대상마다 한 줄. 기한이 가까운 것부터다. */
export function toCases(reports: Report[], now = Date.now()): Case[] {
  return [...Map.groupBy(reports, (row) => `${row.target_type}:${row.target_id}`)].map(([key, own]) => {
    const sorted = own.toSorted(by((row) => at(row.created_at)))
    const [first] = sorted
    // 하루 안에 확인하고 사흘 안에 정한다. 확인했다는 기록은 없으므로 하루가 지나면 정할 기한을 센다.
    const check = at(first.first_check_due) - now
    return { key, reports: sorted, first, people: Math.max(first.open_reports, sorted.length), due: check > 0 ? { ms: check, checked: false } : { ms: at(first.resolve_due) - now, checked: true } }
  }).sort(by((row) => at(row.first.created_at)))
}

/** 6시간이 안 남았거나 기한이 지났으면 급하다. */
export const isUrgent = ({ due }: Pick<Case, 'due'>): boolean => due.ms < DAY / 4
export const isHidden = (row: Report): boolean => /hidden|review/.test(row.target_state)
