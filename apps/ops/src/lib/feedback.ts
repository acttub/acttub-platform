/** 새 앱의 이탈 설문, 노트 평가, 리딩 평가. 본문은 볼 때마다 운영 API 에서만 읽고 저장본이나 캐시에 남기지 않는다. */
import { z } from 'astro/zod'
import { pick } from './format'
import { teamAliases } from './private-data'
import { adminRead, id, time } from './schema'

export const KINDS = { all: '전체', exit_survey: '이탈 설문', note_rating: '노트 평가', reading_rating: '리딩 평가' }

const text = z.string().nullable()
/** 리딩 평가에만 있는 칸. 운영 API 가 옛 버전이면 아예 없다. */
const reading = <T extends z.ZodType>(shape: T) => shape.nullable().default(null)
const item = z.object({
  id: z.string(), kind: z.enum(['exit_survey', 'note_rating', 'reading_rating']), created_at: time, is_team: z.boolean(),
  actor: z.string().regex(/^(익명|배우 [a-f0-9]{8})$/),
  body: text, rating: text, status: text, source: text, trigger: text, practice_id: text,
  reading_session_id: reading(id), reading_mode: reading(z.enum(['read', 'quiz'])), reading_record: reading(z.boolean()),
}).refine((it) => it.kind !== 'reading_rating' || (it.source === 'reading' && (it.rating === 'good' || it.rating === 'bad')))
const list = z.object({ items: z.array(item), limit: z.int(), has_more: z.boolean() })
export type FeedbackItem = z.infer<typeof item>

const RATED: Record<string, string> = {
  helpful: '연습 노트가 도움이 됐어요', not_helpful: '연습 노트가 도움이 안 됐어요', good: '리딩이 좋았어요', bad: '리딩이 아쉬웠어요',
}
/** 의견 한 줄의 제목. */
export const feedbackTitle = (item: FeedbackItem): string => RATED[item.rating ?? ''] ?? '연습을 나가면서 남긴 말'
/** 그 의견이 나온 연습 기록. */
export const feedbackHref = (item: FeedbackItem): string | null =>
  item.reading_session_id ? `/ops/reading-sessions/${item.reading_session_id}` : item.practice_id ? `/ops/sessions/${item.practice_id}` : null

export const feedbackFilters = (params: URLSearchParams) => ({
  includeTeam: params.get('feedback_team') === '1',
  kind: pick(params, 'feedback_kind', KINDS, 'all'),
  showDismissed: params.get('feedback_dismissed') === '1',
})

export const filterFeedback = (items: FeedbackItem[], filters: ReturnType<typeof feedbackFilters>) =>
  items.filter((it) => (filters.includeTeam || !it.is_team)
    && (filters.kind === 'all' || it.kind === filters.kind)
    && (filters.showDismissed || it.status !== 'dismissed'))

export const readFeedback = (includeTeam: boolean) =>
  adminRead('/feedback', list, {
    subject: '리뷰', query: { limit: 100, include_team: includeTeam, exclude_actors: teamAliases() },
    invalid: '리뷰 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.',
  })
