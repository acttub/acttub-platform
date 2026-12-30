/** 리딩 회차의 대본과 배우 녹음. 원문과 음성은 저장본에 남기지 않는다. */
import { z } from 'astro/zod'
import { AdminApiError } from './admin-api'
import { LIMITS, pick } from './format'
import { teamAliases } from './private-data'
import { adminRead, alias, count, id, time, unique } from './schema'

const text = z.string().max(100_000)
const session = z.object({
  id, actor: alias, script_title: z.string().max(200), started_at: time, ended_at: time.nullable(),
  status: z.enum(['in_progress', 'completed', 'stopped']), mode: z.enum(['read', 'quiz']), elapsed_seconds: count, recording_count: count,
})
const line = z.object({
  id, ordinal: count.min(1), kind: z.enum(['dialogue', 'direction', 'scene']), character_name: text.nullable(), text,
  in_range: z.boolean(), is_mine: z.boolean(),
})
const recording = z.object({
  id, line_id: id, attempt_no: count.min(1), duration_ms: count, created_at: time,
  transcript_source: z.enum(['stt', 'none']), transcript: text.nullable(), matched: z.boolean().nullable(),
})
const list = z.object({ sessions: z.array(session).max(100).refine(unique), count }).refine((it) => it.count === it.sessions.length)
const detail = z.object({ session, lines: z.array(line).max(3000).refine(unique), recordings: z.array(recording).max(3000).refine(unique) })
  .refine((it) => new Set(it.lines.map((row) => row.id)).isSupersetOf(new Set(it.recordings.map((row) => row.line_id))))

/** 고를 수 있는 상태. 서버(V31)가 중단(stopped)을 없애 그 필터는 422 다. 옛 회차의 stopped 는 읽기만 한다. */
export const STATUSES = { all: '전체', in_progress: '진행 중', completed: '완료' }
export const STATUS_LABEL = { ...STATUSES, stopped: '중단' }

export const readingFilters = (params: URLSearchParams) => ({
  status: pick(params, 'status', STATUSES, 'all'), limit: pick(params, 'limit', LIMITS, '50'),
})

const options = (what: string, query: Record<string, string> = {}) => ({
  subject: '리딩', query: { ...query, exclude_actors: teamAliases() }, invalid: `리딩 ${what} 응답 형식이 올바르지 않습니다.`,
  messages: { 404: '리딩 자료를 찾을 수 없거나 조회 대상에서 제외되었습니다.' },
})
export const readReadingSessions = (filters: ReturnType<typeof readingFilters>) => adminRead('/reading-sessions', list, options('목록', filters))
export async function readReadingDetail(sessionId: string) {
  if (!id.safeParse(sessionId).success) throw new AdminApiError('올바르지 않은 리딩 회차입니다.')
  return adminRead(`/reading-sessions/${sessionId}`, detail.refine((it) => it.session.id === sessionId.toLowerCase()), options('상세'))
}
