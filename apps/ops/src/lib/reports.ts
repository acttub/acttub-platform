/** 챌린지 쪽 신고(참여작·댓글·챌린지). 한 대상에 온 신고는 한 줄로 묶어 보고, 정할 때도 함께 정한다. */
import { z } from 'astro/zod'
import { AdminApiError } from './admin-api'
import { api, need } from './admin-route'
import { challengeRefOf, readChallengeComments, readChallengeList, readChallengeVideos, type Challenge } from './challenges'
import { count, id, load, time } from './schema'
import { at, by } from './rows'
import { josa } from './words'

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
/** 앱의 신고 창에서 고르는 까닭. */
const REASONS: Record<string, [name: string, words: string]> = {
  copyright: ['저작권', '다른 데서 가져온 것 같아요'], inappropriate: ['부적절한 내용', '보기 불편해요'], duplicate: ['중복해서 올림', '같은 것을 또 올렸어요'], spam: ['스팸', '스팸 같아요'],
}
export const reasonOf = (reason: string): string => REASONS[reason]?.[0] ?? '그 밖'
export const wordsOf = (reason: string): string => REASONS[reason]?.[1] ?? '다른 까닭이에요'
export const RESOLUTIONS: Record<string, string> = { kept_hidden: '계속 숨김', dismissed: '다시 보이게 함' }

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

export type Target = { line: string | null; actor: string | null; at: string | null; /** 댓글이 달린 참여작을 올린 배우. */ host: string | null; hasVideo: boolean }
/** 신고된 것이 누구의 무엇인지. 신고 응답에는 없어서 최근 참여작·댓글·챌린지 목록에서 찾는다. 오래돼 목록에 없으면 비운다. */
export async function findTargets(reports: Report[]): Promise<(report: Report) => Target> {
  const kinds = new Set(reports.map((row) => row.target_type))
  const [videos, comments, challenges] = await Promise.all([
    kinds.has('entry') ? load(() => readChallengeVideos({ visibility: 'all', limit: '100' }), '') : null,
    kinds.has('comment') ? load(readChallengeComments, '') : null,
    kinds.size ? load(readChallengeList, '') : null,
  ])
  const entries = new Map(videos?.data?.entries.map((row) => [row.id, row]))
  const talks = new Map(comments?.data?.comments.map((row) => [row.id, row]))
  const own = new Map(challenges?.data?.challenges.map((row) => [row.id, row]))
  const byRef = new Map<string, Challenge>([...own.values()].map((row) => [challengeRefOf(row.id), row]))
  return ({ target_type, target_id }) => {
    if (target_type === 'challenge') {
      const row = own.get(target_id)
      return { line: row?.line ?? null, actor: row?.host_actor ?? null, at: row?.starts_at ?? null, host: null, hasVideo: false }
    }
    const row = target_type === 'entry' ? entries.get(target_id) : talks.get(target_id)
    return {
      line: (row && byRef.get(row.challenge_ref)?.line) ?? null, actor: row?.actor ?? null, at: row?.created_at ?? null,
      host: row && 'entry_actor' in row ? row.entry_actor : null, hasVideo: target_type === 'entry' && (!row || ('has_video' in row && row.has_video)),
    }
  }
}

const resolution = z.object({ ids: z.array(id).min(1).max(200), resolution: z.enum(['kept_hidden', 'dismissed']), note: z.string().trim().max(500, '남길 말은 500자까지 적을 수 있어요.').transform((value) => value || null) })
/**
 * 한 대상에 온 신고를 함께 정한다. 「계속 숨기기」는 서버가 남은 신고까지 같은 판정으로 닫고, 「다시 보이게 하기」는 남은 신고가
 * 하나도 없어야 풀리므로 하나씩 모두 보낸다.
 */
export async function resolveReports(value: unknown): Promise<string> {
  const { ids, ...body } = need(resolution, value, '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.')
  const [first, ...rest] = ids
  const send = (key: string) => call(`/reports/${key}`, report, { method: 'PATCH', body: { ...body, reviewer: 'ops' } })
  const target = TARGETS[(await send(first)).target_type]
  if (body.resolution === 'kept_hidden') return `${josa(target, '을', '를')} 계속 숨기기로 했어요`
  for (const key of rest) await send(key).catch((error) => { if (!(error instanceof AdminApiError && error.status === 422)) throw error })
  return `${josa(target, '을', '를')} 다시 보이게 했어요`
}
