import { acttubApiUrl, env } from './env'
import { teamActorsJson } from './private-data'

export const FEEDBACK_KINDS = ['exit_survey', 'note_rating', 'reading_rating'] as const
export type FeedbackKind = typeof FEEDBACK_KINDS[number]
const READING_KEYS = ['reading_session_id', 'reading_mode', 'reading_record'] as const
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export type FeedbackItem = {
  id: string
  kind: FeedbackKind
  created_at: string
  actor: string
  is_team: boolean
  body: string | null
  rating: string | null
  status: string | null
  source: string | null
  trigger: string | null
  practice_id: string | null
  /** 리딩 평가에만 채워진다. 운영 API가 옛 버전이면 키가 없으므로 null 로 채운다. */
  reading_session_id: string | null
  reading_mode: 'read' | 'quiz' | null
  reading_record: boolean | null
}
export type FeedbackResult = { items: FeedbackItem[]; limit: number; has_more: boolean }
export type FeedbackFilters = { includeTeam: boolean; kind: string; showDismissed: boolean }
export function feedbackFilters(params: URLSearchParams): FeedbackFilters {
  return {
    includeTeam: params.get('feedback_team') === '1',
    kind: (FEEDBACK_KINDS as readonly string[]).includes(params.get('feedback_kind') ?? '') ? params.get('feedback_kind')! : 'all',
    showDismissed: params.get('feedback_dismissed') === '1',
  }
}
export function filterFeedback(items: FeedbackItem[], filters: FeedbackFilters) {
  return items.filter(item => (filters.includeTeam || !item.is_team)
    && (filters.kind === 'all' || item.kind === filters.kind)
    && (filters.showDismissed || item.status !== 'dismissed'))
}
/** 옛 응답(리딩 필드 없음)은 null 로 채운다. 키가 있으면 값은 그대로 두고 validItem 이 검사한다. */
function withReadingKeys(item: any) {
  if (!item || typeof item !== 'object' || Array.isArray(item)) return item
  const filled = { ...item }
  for (const key of READING_KEYS) if (!(key in filled)) filled[key] = null
  return filled
}
function validItem(item: any): item is FeedbackItem {
  return item && typeof item.id === 'string' && (FEEDBACK_KINDS as readonly string[]).includes(item.kind)
    && typeof item.created_at === 'string' && Number.isFinite(Date.parse(item.created_at))
    && typeof item.actor === 'string' && (item.actor === '익명' || /^배우 [a-f0-9]{8}$/.test(item.actor))
    && typeof item.is_team === 'boolean'
    && ['body', 'rating', 'status', 'source', 'trigger', 'practice_id'].every(key => item[key] === null || typeof item[key] === 'string')
    && (item.reading_session_id === null || (typeof item.reading_session_id === 'string' && uuid.test(item.reading_session_id)))
    && (item.reading_mode === null || item.reading_mode === 'read' || item.reading_mode === 'quiz')
    && (item.reading_record === null || typeof item.reading_record === 'boolean')
    && (item.kind !== 'reading_rating' || (['good', 'bad'].includes(item.rating) && item.source === 'reading'))
}
/** 본문은 요청마다 인증된 API에서만 읽고 스냅샷/전역 캐시에 저장하지 않는다. */
export async function readFeedback(includeTeam: boolean, request: typeof fetch = fetch, token = env('ACTTUB_ADMIN_TOKEN')): Promise<FeedbackResult> {
  if (!token) throw new Error('리뷰 조회용 서버 인증 설정이 없습니다.')
  const params = new URLSearchParams({ limit: '100', include_team: String(includeTeam) })
  const actors = teamActorsJson().actors.map(item => item.actor)
  if (actors.length) params.set('exclude_actors', actors.join(','))
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 15_000)
  try {
    const response = await request(acttubApiUrl(`/v2/admin/feedback?${params}`), {
      headers: { Authorization: `Bearer ${token}` }, cache: 'no-store', signal: controller.signal,
    })
    if (!response.ok) throw new Error(response.status === 404
      ? '리뷰 조회 API가 아직 운영에 배포되지 않았습니다.' : `리뷰 조회 실패 (HTTP ${response.status})`)
    const data = await response.json()
    const items = Array.isArray(data?.items) ? data.items.map(withReadingKeys) : null
    if (!items || !items.every(validItem) || typeof data.has_more !== 'boolean' || !Number.isInteger(data.limit)) {
      throw new Error('리뷰 응답 형식이 올바르지 않습니다. 빈 목록으로 처리하지 않았습니다.')
    }
    return { items, has_more: data.has_more, limit: data.limit }
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') throw new Error('리뷰 조회가 15초를 넘겼습니다. 다시 조회해 주세요.')
    // 네트워크 라이브러리 예외에 요청 헤더나 응답 본문이 섞이지 않도록 알려진 오류만 내보낸다.
    if (error instanceof Error && /^(리뷰 )/.test(error.message)) throw error
    throw new Error('리뷰 서버에 연결하지 못했습니다. 다시 조회해 주세요.')
  } finally { clearTimeout(timer) }
}
