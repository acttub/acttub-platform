/**
 * 챌린지의 참여작, 댓글, 목록. 볼 때마다 운영 API 에서 읽고 저장본(ops-data)에는 남기지 않는다.
 * 팀 계정이 쓴 댓글과 연 챌린지도 빼지 않고 「팀」으로 표시한다.
 */
import { createHash } from 'node:crypto'
import { z } from 'astro/zod'
import { daysBetween, kstDate } from './days'
import { teamAliases } from './private-data'
import { at } from './rows'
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
export const VISIBILITY = { all: '전체', public: '공개', private: '비공개' }
export const STATE_LABEL = { active: '진행 중', scheduled: '예정', ended: '종료' }

const read = <T>(path: string, subject: string, shape: z.ZodType<T>, query: Record<string, string | number>) =>
  adminRead(path, shape, {
    subject, query: { ...query, exclude_actors: teamAliases() },
    invalid: `${subject} 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.`,
  })

/** 서버가 한 번에 주는 가장 많은 수다. */
export const readChallengeVideos = () => read('/challenge-videos', '챌린지 영상 목록', videoList, { visibility: 'all', limit: 100 })
export const readChallengeComments = () => read('/challenge-comments', '댓글', commentList, { limit: COMMENT_LIMIT })
export const readChallengeList = () => read('/challenges', '챌린지 목록', challengeList, { limit: 100 })

export function hostLabel(row: Pick<Challenge, 'origin' | 'host_actor' | 'host_is_team'>): string {
  if (row.origin === 'team') return 'Acttub 공식(관리자)'
  if (row.host_is_team) return `팀 계정 · 배우 ${row.host_actor ?? '—'}`
  return row.host_actor ? `배우 ${row.host_actor}` : '주최자 탈퇴'
}

const MODERATION: Record<string, string> = { visible: '노출', review: '검토 중', hidden: '숨김' }
export const moderationLabel = (value: string): string => MODERATION[value] ?? value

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

/** 「이번 주 대사」로 정한 챌린지가 지금 어느 주의 것인지. 정하지 않았으면 null 이다. 날은 서버처럼 한국 날짜로 센다. */
export function weekLine({ featured_on: day, state }: Pick<Challenge, 'featured_on' | 'state'>, now = Date.now()): string | null {
  if (!day) return null
  const today = kstDate(now)!, past = daysBetween(day, today)
  if (past < 0) return `${dayWord(day, today)}부터 이번 주 대사`
  return state === 'active' ? '이번 주 대사' : past < 14 ? '지난주 대사' : `${dayWord(day, today)} 주의 대사`
}
/** 「사흘 남음」 「끝남」. */
export const leftWord = ({ state, starts_at, ends_at }: Pick<Challenge, 'state' | 'starts_at' | 'ends_at'>, now = Date.now()): string =>
  state === 'ended' ? '끝남' : state === 'scheduled' ? `${dayWord(kstDate(starts_at)!, kstDate(now)!)}에 시작` : `${spanWord(at(ends_at) - now)} 남음`

/** 묶음 머리에 쓸 짧은 대사(첫 줄, 최대 40자). */
export function shortLine(line: string, max = 40): string {
  const first = line.trim().split(/\s*\n\s*/)[0]
  return first.length > max ? `${first.slice(0, max)}…` : first
}
