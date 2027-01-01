/**
 * 챌린지의 참여작, 댓글, 목록. 볼 때마다 운영 API 에서 읽고 저장본(ops-data)에는 남기지 않는다.
 * 팀 계정이 쓴 댓글과 연 챌린지도 빼지 않고 「팀」으로 표시한다.
 */
import { createHash } from 'node:crypto'
import { z } from 'astro/zod'
import { api, need, parseForm, refuse, type Done } from './admin-route'
import { dayTrouble, DURATIONS, LINE_MAX, lengthOf, tidyLine } from './challenge-form'
import { daysBetween, kstDate } from './days'
import { num } from './format'
import { teamAliases } from './private-data'
import { at, by } from './rows'
import { adminRead, alias, count, id, maybeCount, time, unique } from './schema'
import { dayWord, spanWord } from './words'

const label = z.string().regex(/^[^\u0000-\u001f\u007f<>]{1,64}$/)
const text = (max: number) => z.string().min(1).max(max)
const visibility = z.enum(['public', 'private'])

const entry = z.object({
  id, actor: alias, created_at: time, visibility, status: label, challenge_kind: label, challenge_ref: alias, has_video: z.boolean(),
  /** 받은 좋아요(팀 계정 포함)와 그중 팀 밖 배우가 누른 것. */
  likes: maybeCount, outside_likes: maybeCount,
})
const comment = z.object({
  id, entry_id: id, entry_actor: alias, entry_is_team: z.boolean(), entry_visibility: visibility, challenge_ref: alias,
  actor: alias, actor_is_team: z.boolean(), body: z.string().min(1).refine((body) => [...body].length <= 500),
  status: z.enum(['visible', 'hidden']), created_at: time,
})
const challenge = z.object({
  id, line: text(400), work: text(200), character: text(200).nullish(), origin: z.enum(['team', 'member']), host_actor: alias.nullish(),
  host_is_team: z.boolean(), duration_days: count, featured_on: z.iso.date().nullish(), starts_at: time, ends_at: time,
  state: z.enum(['active', 'scheduled', 'ended']), moderation: text(32), entries: count, public_entries: count, outside_entries: count,
  likes: maybeCount, outside_likes: maybeCount,
})
const videoList = z.object({ entries: z.array(entry).refine(unique), count }).refine((it) => it.count >= it.entries.length)
const commentList = z.object({ comments: z.array(comment), count }).refine((it) => it.count >= it.comments.length)
const challengeList = z.object({ challenges: z.array(challenge), count }).refine((it) => it.count >= it.challenges.length)
export type ChallengeComment = z.infer<typeof comment>
export type Challenge = z.infer<typeof challenge>

export const COMMENT_LIMIT = 200

const read = <T>(path: string, subject: string, shape: z.ZodType<T>, query: Record<string, string | number>) =>
  adminRead(path, shape, {
    subject, query: { ...query, exclude_actors: teamAliases() },
    invalid: `${subject} 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.`,
  })

/** 서버가 한 번에 주는 가장 많은 수다. */
export const readChallengeVideos = () => read('/challenge-videos', '챌린지 영상 목록', videoList, { visibility: 'all', limit: 100 })
export const readChallengeComments = () => read('/challenge-comments', '댓글', commentList, { limit: COMMENT_LIMIT })
export const readChallengeList = () => read('/challenges', '챌린지 목록', challengeList, { limit: 100 })

/** 영상 API 의 challenge_ref = left(md5(challenge_id), 8). 같은 식으로 목록 ID 를 바꾼다. */
export const challengeRefOf = (challengeId: string): string => createHash('md5').update(challengeId).digest('hex').slice(0, 8)

/**
 * 참여작을 챌린지별로 묶는다. 순서는 챌린지 목록(진행 중 → 예정 → 종료)을 따르고, 목록에 없는 챌린지는 challenge 없이 맨 뒤에 둔다.
 * @param keyOf 참여작에서, @param challengeKeyOf 챌린지에서 같은 짧은 표식을 꺼낸다.
 */
export function groupByChallenge<Row>(rows: Row[], keyOf: (row: Row) => string, challenges: Challenge[] | null | undefined, challengeKeyOf: (challenge: Challenge) => string) {
  const byKey = Map.groupBy(rows, keyOf)
  const listed = new Map((challenges ?? []).map((item) => [challengeKeyOf(item), item]))
  return [...listed.keys().filter((key) => byKey.has(key)), ...byKey.keys().filter((key) => !listed.has(key))]
    .map((key) => ({ key, challenge: listed.get(key) ?? null, rows: byKey.get(key)! }))
}

/** 「사흘 남음」 「끝남」. */
export const leftWord = ({ state, starts_at, ends_at }: Pick<Challenge, 'state' | 'starts_at' | 'ends_at'>, now = Date.now()): string =>
  state === 'ended' ? '끝남' : state === 'scheduled' ? `${dayWord(kstDate(starts_at)!, kstDate(now)!)}에 시작` : `${spanWord(at(ends_at) - now)} 남음`

/** 묶음 머리에 쓸 짧은 대사(첫 줄, 최대 40자). */
export function shortLine(line: string, max = 40): string {
  const first = line.trim().split(/\s*\n\s*/)[0]
  return first.length > max ? `${first.slice(0, max)}…` : first
}

type Featured = Pick<Challenge, 'featured_on' | 'state' | 'moderation'>
/** 지금 홈에 「이번 주 대사」로 나오는 챌린지. 서버처럼 첫날이 오늘까지인 것 가운데 가장 늦은 것을 고른다. */ const nowFeatured = (all: Featured[], today: string) =>
  all.filter((row) => row.state === 'active' && row.moderation === 'visible' && row.featured_on && row.featured_on <= today).sort(by((row) => row.featured_on!)).at(-1)

/** 「이번 주 대사」로 정한 챌린지가 어느 주의 것인지. 정하지 않았으면 null 이다. 날은 서버처럼 한국 날짜로 센다. */
export function weekLine(row: Featured, all: Featured[], now = Date.now()): string | null {
  const { featured_on: day } = row
  if (!day) return null
  const today = kstDate(now)!, past = daysBetween(day, today)
  if (past < 0) return `${dayWord(day, today)}부터 이번 주 대사`
  return nowFeatured(all, today) === row ? '이번 주 대사' : past >= 7 && past < 14 ? '지난주 대사' : `${dayWord(day, today)} 주의 대사`
}

export const CHALLENGE_TABS = { now: '하고 있는 것', week: '이번 주 대사로 정한 것', ended: '끝난 것', hidden: '숨긴 것' }
/** 새로 연 것부터. 「이번 주 대사로 정한 것」은 지금 나오는 것과 그 뒤에 나올 것을 날짜 순서로 둔다. */
export function inTab(all: Challenge[], tab: keyof typeof CHALLENGE_TABS, now = Date.now()): Challenge[] {
  const today = kstDate(now)!, shown = all.filter((row) => row.moderation === 'visible')
  if (tab === 'hidden') return all.filter((row) => row.moderation !== 'visible').sort(by((row) => -at(row.starts_at)))
  if (tab === 'week') return shown.filter((row) => row === nowFeatured(shown, today) || (row.featured_on && row.featured_on > today)).sort(by((row) => row.featured_on!))
  return shown.filter((row) => (row.state === 'ended') === (tab === 'ended')).sort(by((row) => -at(row.starts_at)))
}

const call = api('챌린지', {
  challenge_not_found: '이 챌린지가 없어요. 목록을 다시 불러와 주세요.',
  featured_date_conflict: '그날에는 이미 다른 대사가 있어요. 다른 날을 골라 주세요.',
  request_fingerprint_mismatch: '조금 전에 누른 것으로 이미 열렸어요. 챌린지 목록을 확인해 주세요.',
})
/** 답은 앱이 읽는 카드다. 옵스는 열렸는지만 본다. */
const made = z.object({ id })
const words = (max: number, message: string) => z.string().trim().refine((value) => lengthOf(value) <= max, message).transform((value) => value || undefined).optional()
const opening = z.object({
  request_id: id,
  line: z.string().transform(tidyLine).refine((line) => line, '대사를 적어 주세요.').refine((line) => lengthOf(line) <= LINE_MAX, `대사는 ${LINE_MAX}자까지 적을 수 있어요.`),
  work: z.string().trim().min(1, '작품을 적어 주세요. 지은 대사면 「창작」이라고 적어요.').refine((work) => lengthOf(work) <= 100, '작품은 100자까지 적을 수 있어요.'),
  character: words(100, '인물은 100자까지 적을 수 있어요.'),
  scene_note: words(500, '장면 설명은 500자까지 적을 수 있어요.'),
  duration_days: z.coerce.number().refine((days) => (DURATIONS as readonly number[]).includes(days), '7일이나 14일을 골라 주세요.'),
  featured_on: z.iso.date().or(z.literal('')).optional(),
})
/** 쓸 수 없는 첫날은 화면이 먼저 막는다. 화면을 연 뒤에 생긴 것은 여기와 서버가 막는다. */
export async function openChallenge(sent: unknown, now = Date.now()): Promise<Done> {
  const { featured_on: day, ...body } = parseForm(opening, sent)
  const trouble = day ? dayTrouble(day, { days: body.duration_days, today: kstDate(now)!, taken: [] }) : null
  if (trouble) refuse(422, trouble)
  await call('/challenges', made, { method: 'POST', body: { ...body, featured_on: day || undefined } })
  return { done: '챌린지를 열었어요', go: '/ops/challenges' }
}

const MODERATIONS = ['visible', 'review', 'hidden'] as const
const moderating = z.object({ id, moderation: z.enum(MODERATIONS), was: z.enum(MODERATIONS), entries: z.coerce.number().int().nonnegative() })
export async function moderateChallenge(sent: unknown): Promise<Done> {
  const { id: key, moderation, was, entries } = need(moderating, sent, '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.')
  await call(`/challenges/${key}/moderation`, made, { method: 'PATCH', body: { moderation } })
  const what = entries ? `챌린지와 참여작 ${num(entries)}편을` : '챌린지를'
  return { done: `${what} ${moderation === 'visible' ? '다시 보이게 했어요' : '숨겼어요'}`, undo: { id: key, moderation: was, was: moderation, entries } }
}
