/** 챌린지 쪽 신고(참여작·댓글·챌린지). 한 대상에 온 신고는 한 줄로 묶어 보고, 정할 때도 함께 정한다. */
import { z } from 'astro/zod'
import { AdminApiError } from './admin-api'
import { api, need, refuse } from './admin-route'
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
/** 마친 신고에 적는 말. 정할 때의 모습은 서버에 남지 않아 무엇이 바뀌었는지는 적지 않고, 옆에 지금 모습을 함께 적는다. */
export const RESOLUTIONS: Record<string, string> = { kept_hidden: '숨기기로 함', dismissed: '숨기지 않기로 함' }

/** 신고된 것의 지금 모습(서버의 target_state). 참여작은 공개 범위까지 온다. */
const STATES: Record<string, string> = {
  public: '지금 공개돼 있어요', visible: '지금 공개돼 있어요', private: '배우가 나만 보기로 바꿨어요', deleted: '이미 지워졌어요',
  hidden_by_report: '지금 가려져 있어요', hidden: '지금 가려져 있어요', review: '검토하는 동안 가려져 있어요',
}
type Seen = Pick<Report, 'target_type' | 'target_state'>
const HIDDEN = ['hidden_by_report', 'hidden', 'review'], SHOWN = ['public', 'visible']
export const stateOf = ({ target_state }: Seen): string => STATES[target_state] ?? '지금 모습을 알 수 없어요'
export const isHidden = ({ target_state }: Seen): boolean => HIDDEN.includes(target_state)

export type Choice = {
  send: 'kept_hidden' | 'dismissed'
  label: string
  /** 누르기 전에 묻는 말. 없으면 묻지 않고 바로 보낸다. */
  ask?: string
  detail?: string
  /** 지금 모습을 그대로 두는 쪽. 파란 단추다. */
  stays?: true
  /** 앱에서 사라지게 하는 쪽. 묻는 창의 단추가 빨갛다. */
  danger?: true
  done: string
  /** 정한 뒤의 모습. 서버의 답이 이와 다르면 `done` 대신 지금 모습을 알린다. */
  after: string[]
}
const ONCE = '한 번 정하면 이 신고는 다시 열 수 없어요.'
/**
 * 지금 모습에서 할 수 있는 판정. 같은 값도 모습에 따라 하는 일이 다르다. kept_hidden 은 보이던 참여작을 숨기지만 보이는 댓글과 챌린지는
 * 그대로 두고, dismissed 는 신고로 가려진 것만 풀고 팀이 숨긴 챌린지는 풀지 않는다(docs/specs/challenge/report.md). 모르는 모습이면 없다.
 */
export function choicesOf(seen: Seen): Choice[] {
  const { target_type: type, target_state: state } = seen
  const kind = TARGETS[type], it = josa(kind, '을', '를'), author = type === 'comment' ? '쓴' : '올린'
  const leave: Omit<Choice, 'label'> = { send: 'dismissed', stays: true, done: `${it} 그대로 두기로 했어요`, after: [state] }
  const keep: Omit<Choice, 'label'> = { send: 'kept_hidden', stays: true, done: `${it} 계속 숨기기로 했어요`, after: HIDDEN }

  if (state === 'deleted') return [{ ...leave, label: '확인했어요, 마치기', done: `신고를 마쳤어요. ${josa(kind, '은', '는')} ${stateOf(seen)}` }]
  if (type === 'challenge' && state === 'hidden') return [{ ...keep, label: '숨긴 채로 마치기', ask: `이 ${it} 숨긴 채로 마칠까요?`, detail: ONCE }]
  if (isHidden(seen)) {
    return [
      { send: 'dismissed', label: '다시 보이게 하기', ask: `이 ${it} 다시 보이게 할까요?`, detail: `${ONCE} 누르면 앱에 바로 다시 보여요.`, done: `${it} 다시 보이게 했어요`, after: SHOWN },
      { ...keep, label: '계속 숨기기', ask: `이 ${it} 계속 숨길까요?`, detail: type === 'challenge' ? ONCE : `${ONCE} ${author} 배우에게는 계속 「확인 중」으로 보여요.` },
    ]
  }
  if (type !== 'entry') return state === 'visible' ? [{ ...leave, label: '그대로 두고 마치기', ask: `이 ${it} 그대로 두고 마칠까요?`, detail: `${ONCE} ${josa(kind, '은', '는')} 지금처럼 앱에 보여요.` }] : []
  if (state !== 'public' && state !== 'private') return []
  const [gone, stay] = state === 'public'
    ? ['누르면 앱에서 바로 사라져요.', '참여작은 지금처럼 앱에 보여요.']
    : ['배우가 다시 공개해도 보이지 않아요.', '지금은 올린 배우만 볼 수 있고, 배우가 다시 공개하면 앱에 보여요.']
  return [
    { send: 'kept_hidden', danger: true, label: '숨기기', ask: '이 참여작을 숨길까요?', detail: `${gone} 여기서는 되돌릴 수 없고, 올린 배우에게는 「확인 중」으로 보여요.`, done: '참여작을 숨겼어요', after: HIDDEN },
    { ...leave, label: '그대로 두기', ask: '이 참여작을 그대로 둘까요?', detail: `${ONCE} ${stay}` },
  ]
}

const call = api('신고', { report_not_found: '이 신고가 없어요. 목록을 다시 불러와 주세요.', report_already_reviewed: '이미 정한 신고예요. 목록을 다시 불러와 주세요.' })
/** 오래된 것부터 한 번에 50개씩 온다. 마친 것은 방금 정한 것이 맨 뒤에 있어 끝까지 읽는다. 90일 치만 남아 있다. */
const PAGES = { received: 4, reviewed: 40 }
export async function readReports(status: 'received' | 'reviewed'): Promise<{ reports: Report[]; more: boolean }> {
  const reports: Report[] = []
  let cursor: string | undefined
  for (let turn = 0; turn < PAGES[status]; turn++) {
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
  count: number
  due: { ms: number; checked: boolean }
}
/** 대상마다 한 줄. 기한이 가까운 것부터다. */
export function toCases(reports: Report[], now = Date.now()): Case[] {
  return [...Map.groupBy(reports, (row) => `${row.target_type}:${row.target_id}`)].map(([key, own]) => {
    const sorted = own.toSorted(by((row) => at(row.created_at)))
    const [first] = sorted
    // 하루 안에 확인하고 사흘 안에 정한다. 확인했다는 기록은 없으므로 하루가 지나면 정할 기한을 센다.
    const check = at(first.first_check_due) - now
    return { key, reports: sorted, first, count: Math.max(first.open_reports, sorted.length), due: check > 0 ? { ms: check, checked: false } : { ms: at(first.resolve_due) - now, checked: true } }
  }).sort(by((row) => at(row.first.created_at)))
}

/** 6시간이 안 남았거나 기한이 지났으면 급하다. */
export const isUrgent = ({ due }: Pick<Case, 'due'>): boolean => due.ms < DAY / 4

export type Target = { line: string | null; actor: string | null; at: string | null; /** 댓글이 달린 참여작을 올린 배우. */ host: string | null; hasVideo: boolean }
/** 신고된 것이 누구의 무엇인지. 신고 응답에는 없어서 최근 참여작·댓글·챌린지 목록에서 찾는다. 오래돼 목록에 없으면 비운다. */
export async function findTargets(reports: Report[]): Promise<(report: Report) => Target> {
  const kinds = new Set(reports.map((row) => row.target_type))
  const [videos, comments, challenges] = await Promise.all([
    kinds.has('entry') ? load(readChallengeVideos, '') : null,
    kinds.has('comment') ? load(readChallengeComments, '') : null,
    kinds.size ? load(readChallengeList, '') : null,
  ])
  const entries = new Map(videos?.data?.entries.map((row) => [row.id, row]))
  const talks = new Map(comments?.data?.comments.map((row) => [row.id, row]))
  const own = new Map(challenges?.data?.challenges.map((row) => [row.id, row]))
  const byRef = new Map<string, Challenge>([...own.values()].map((row) => [challengeRefOf(row.id), row]))
  return ({ target_type, target_id, target_state }) => {
    if (target_type === 'challenge') {
      const row = own.get(target_id)
      return { line: row?.line ?? null, actor: row?.host_actor ?? null, at: row?.starts_at ?? null, host: null, hasVideo: false }
    }
    const row = target_type === 'entry' ? entries.get(target_id) : talks.get(target_id)
    return {
      line: (row && byRef.get(row.challenge_ref)?.line) ?? null, actor: row?.actor ?? null, at: row?.created_at ?? null,
      host: row && 'entry_actor' in row ? row.entry_actor : null, hasVideo: target_type === 'entry' && target_state !== 'deleted' && (!row || ('has_video' in row && row.has_video)),
    }
  }
}

const decision = z.object({
  ids: z.array(id).min(1).max(200), target_type: report.shape.target_type, target_state: z.string(), resolution: z.enum(['kept_hidden', 'dismissed']),
  note: z.string().trim().max(500, '남길 말은 500자까지 적을 수 있어요.').transform((value) => value || null),
})
/**
 * 한 대상에 온 신고를 함께 정한다. kept_hidden 은 서버가 남은 신고까지 같은 판정으로 닫고, dismissed 는 남은 신고가 하나도 없어야
 * 풀리므로 하나씩 모두 보낸다. 화면에서 보던 모습에 없는 판정은 보내지 않는다.
 */
export async function resolveReports(value: unknown): Promise<string> {
  const wrong = '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.'
  const { ids, resolution, note, ...seen } = need(decision, value, wrong)
  const choice = choicesOf(seen).find(({ send }) => send === resolution) ?? refuse(400, wrong)
  const send = (key: string) => call(`/reports/${key}`, report, { method: 'PATCH', body: { resolution, note, reviewer: 'ops' } })
  const [first, ...rest] = ids
  let now = await send(first)
  if (resolution === 'dismissed') {
    for (const key of rest) {
      now = await send(key).catch((error) => {
        if (error instanceof AdminApiError && error.status === 422) return now // 그사이 다른 사람이 정했다
        throw error
      })
    }
  }
  return choice.after.includes(now.target_state) ? choice.done : `신고를 마쳤어요. ${josa(TARGETS[now.target_type], '은', '는')} ${stateOf(now)}`
}
