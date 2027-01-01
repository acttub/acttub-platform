/** 코칭 대화 원문과, 자문단 대화에 코치가 쓴 성격(SOMA-622). 저장하지 않고 볼 때마다 운영 API 에서 받는다. */
import { z } from 'astro/zod'
import { adminRead } from './schema'

const maybe = z.string().nullish().transform((value) => value ?? null)
const turn = z.object({ turn_index: z.number(), role: z.string(), text: z.string().nullable().transform((value) => value ?? '') })
const coachSession = z.object({
  coach_session_id: z.string(), created_at: z.string(), status: maybe, close_reason: maybe, situation: maybe, character_context: maybe,
  goal: maybe, turns: z.array(turn).transform((turns) => turns.toSorted((a, b) => a.turn_index - b.turn_index)),
  /** 1시간짜리 서명 주소. 지워진 영상이거나 서명에 실패했으면 null. */
  video_url: maybe,
})
/** persona 는 코치가 그 대화에 쓴 성격이다. a·b1 교대 뒤로는 자문위원별 프롬프트 id(예: advisor-1)가 들어온다. */
const advisorSession = coachSession.extend({ actor: z.string(), advisor_hash: z.string().toLowerCase(), persona: maybe })
const coachPayload = z.object({ sessions: z.array(coachSession) })
export const advisorPayload = z.object({ sessions: z.array(advisorSession), advisor_accounts: z.number().catch(0) })
export type CoachSession = z.infer<typeof coachSession>
export type AdvisorSession = z.infer<typeof advisorSession>

/** 서버 /v2/admin/sessions 의 상한. 넘겨 보내면 422 다. */
export const MAX_SESSIONS = 50
export const readCoachSessions = async (query: { limit: number; ids?: string[] }) =>
  (await adminRead('/sessions', coachPayload, { subject: '세션', query })).sessions

/** 자문단 한 기수를 한 번에 다 받는다. 서버 상한(MAX_ADVISOR_SESSIONS)과 같은 값이다. */
export const MAX_ADVISOR_SESSIONS = 200
export const readAdvisorSessions = () => adminRead('/advisor-sessions', advisorPayload, {
  subject: '자문단 대화', query: { limit: MAX_ADVISOR_SESSIONS }, invalid: '운영 API advisor-sessions 응답 형식이 예상과 다르다',
})

/** 코치가 쓴 성격. 「성격 A」 「전용 성격」. 적히지 않았으면 null 이다. */
export const personaWord = (persona: string | null | undefined): string | null =>
  !persona ? null : persona === 'a' || persona === 'b1' ? `성격 ${persona.toUpperCase()}` : '전용 성격'
