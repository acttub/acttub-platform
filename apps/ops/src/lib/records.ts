/** 연습 기록 한 줄에 적는 말: 어떻게 끝났나, 제목, 덧붙이는 한 줄. 배우 화면과 기록 화면이 함께 쓴다. */
import { MAX_SESSIONS, readCoachSessions, type CoachSession } from './advisor-sessions'
import { challengeRefOf, readChallengeComments, readChallengeList, readChallengeVideos } from './challenges'
import { DAY } from './days'
import { num } from './format'
import { readReadingSessions } from './reading-records'
import { at, list } from './rows'
import { load } from './schema'
import type { SessionRow } from './snapshot'
import { FEATURES, type Use } from './uses'
import { pieces } from './words'

export type End = { key: string; text: string; tone?: 'blue' | 'amber' }

// 서버가 적는 까닭의 뜻은 docs/specs/practice/coach.md 의 표를 따른다.
const CLOSED: Record<string, End> = {
  exhausted: { key: 'coach', text: '코치가 마무리' }, purpose_closed: { key: 'coach', text: '코치가 마무리' }, user_ended: { key: 'actor', text: '배우가 끝냄' },
  limit: { key: 'limit', text: '답 횟수를 다 씀' }, input_rejected: { key: 'rejected', text: '코칭할 수 없는 영상', tone: 'amber' }, system_failure: { key: 'broken', text: '마무리 글을 못 씀', tone: 'amber' },
}
/** 하루가 지나도록 닫히지 않은 대화는 중간에 멈춘 것으로 본다. 마지막으로 말한 때는 서버가 주지 않는다. */
export function coachEnd(row: Pick<SessionRow, 'status' | 'created_at' | 'coach_session_id' | 'coach_status' | 'close_reason'>, now = Date.now()): End {
  if (row.status === 'failed') return { key: 'failed', text: '영상 분석 실패', tone: 'amber' }
  const fresh = now - at(row.created_at) < DAY
  if (!row.coach_session_id) return fresh ? { key: 'talking', text: '영상을 보는 중', tone: 'blue' } : { key: 'unstarted', text: '대화 전에 멈춤' }
  if (row.coach_status === 'open') return fresh ? { key: 'talking', text: '이야기하는 중', tone: 'blue' } : { key: 'stopped', text: '중간에 멈춤' }
  return CLOSED[row.close_reason ?? ''] ?? { key: 'closed', text: '끝남' }
}
export function readingEnd(row: { status: string; recording_count?: number; elapsed_seconds?: number }): End {
  if (row.status === 'completed') return { key: 'completed', text: '끝까지 읽음' }
  if (row.status === 'stopped') return { key: 'stopped', text: '중간에 그만둠' }
  return row.recording_count === 0 && (row.elapsed_seconds ?? 60) < 30 ? { key: 'in_progress', text: '시작만 함' } : { key: 'in_progress', text: '읽는 중' }
}
export const MODES = { read: '읽기', quiz: '외우기' }

/** 배우가 코칭을 시작하며 적은 것에서 제목을 고른다. 앱은 묻지 않으므로 비어 있을 때가 많다. */
export const coachTitle = (session: Pick<CoachSession, 'situation' | 'goal' | 'character_context'> | null | undefined): string | null =>
  [session?.situation, session?.goal, session?.character_context].map((value) => value?.trim().split('\n')[0]).find(Boolean) ?? null

export const idOf = (use: Use): string => use.activity_id.slice(use.feature.length + 1)
const indexed = <Row>(rows: Row[] | null | undefined, key: (row: Row) => string) => new Map((rows ?? []).map((row) => [key(row), row]))

/**
 * 연습 몇 줄의 제목과 내용을 한 번에 받는다. 리딩과 챌린지는 서버가 최근 100개만 주므로 오래된 것은 비어 있다. 못 받은 것도 비워 둔다.
 * `challenges` 를 켜면 챌린지의 대사와 댓글 수까지 받는다.
 */
export async function readDetails(uses: Use[], core: Record<string, any> | null, { challenges = false } = {}) {
  const has = (feature: Use['feature']) => uses.some((use) => use.feature === feature)
  const rows = indexed(list(core?.sessions) as SessionRow[], (row) => row.practice_session_id)
  const ids = uses.flatMap((use) => (use.feature === 'coaching' && rows.get(idOf(use))?.coach_session_id) || []).slice(0, MAX_SESSIONS)
  const entries = challenges && has('challenge')
  const [readings, talks, videos, comments, lines] = await Promise.all([
    has('reading') ? load(() => readReadingSessions('all'), '') : null,
    ids.length ? load(() => readCoachSessions({ limit: MAX_SESSIONS, ids }), '') : null,
    entries ? load(readChallengeVideos, '') : null,
    entries ? load(readChallengeComments, '') : null,
    entries ? load(readChallengeList, '') : null,
  ])
  const reading = indexed(readings?.data?.sessions, (row) => row.id), talk = indexed(talks?.data, (row) => row.coach_session_id)
  const entry = indexed(videos?.data?.entries, (row) => row.id), line = indexed(lines?.data?.challenges, (row) => challengeRefOf(row.id))
  const replies = comments?.data && Map.groupBy(comments.data.comments, (row) => row.entry_id)

  function title(use: Use): string | null {
    if (use.feature === 'reading') return reading.get(idOf(use))?.script_title ?? null
    if (use.feature === 'coaching') return coachTitle(talk.get(rows.get(idOf(use))?.coach_session_id ?? ''))
    return line.get(entry.get(idOf(use))?.challenge_ref ?? '')?.line.split('\n')[0] ?? null
  }
  return {
    title, rows, entry,
    /** 「리딩 · 우산 두 개」. 챌린지의 대사를 모르면 「챌린지 참여」. */
    headline: (use: Use): string => (use.feature === 'challenge' && !title(use) ? '챌린지 참여' : [FEATURES[use.feature], title(use)].filter(Boolean).join(' · ')),
    note(use: Use): string {
      const id = idOf(use)
      if (use.feature === 'reading') {
        const row = reading.get(id)
        return [readingEnd(row ?? use).text, row && (row.recording_count ? `녹음 ${pieces(row.recording_count)}` : '녹음 없음')].filter(Boolean).join(' · ')
      }
      if (use.feature === 'coaching') {
        const row = rows.get(id)
        return [row?.coach_session_id && (row.turns_actor ? `배우가 ${num(row.turns_actor)}번 답함` : '배우가 답하지 않음'), row ? coachEnd(row).text : use.status === 'failed' && '영상 분석 실패'].filter(Boolean).join(' · ')
      }
      const row = entry.get(id)
      if (use.status !== 'visible') return '가려져 있어요'
      return row ? [row.visibility === 'public' ? '공개' : '나만 보기', row.likes != null && `좋아요 ${num(row.likes)}`, replies && `댓글 ${num(replies.get(id)?.length ?? 0)}`].filter(Boolean).join(' · ') : ''
    },
  }
}
export type Details = Awaited<ReturnType<typeof readDetails>>

const PLACES = { coaching: 'sessions', reading: 'reading-sessions', challenge: 'challenge-videos' }
export const useHref = (use: Use): string => `/ops/${PLACES[use.feature]}/${idOf(use)}`
