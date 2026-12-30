/**
 * 코칭 대화 원문. /ops/sessions 와 자문단 기록(/ops/advisors, SOMA-622)이 함께 쓴다.
 * 자문단 응답의 사람 표시는 가명과 자문위원 목록 해시뿐이다. 회차는 이름 기준으로 센다(한 사람이 계정을 둘 쓸 수 있다).
 */
import { z } from 'astro/zod'
import { advisorNames, UNKNOWN_ADVISOR } from './people'
import { adminRead } from './schema'

const maybe = z.string().nullish().transform((value) => value ?? null)
const turn = z.object({ turn_index: z.number(), role: z.string(), text: z.string().nullable().transform((value) => value ?? '') })
const coachSession = z.object({
  coach_session_id: z.string(), created_at: z.string(), status: maybe, close_reason: maybe, situation: maybe, character_context: maybe,
  subtext: maybe, turns: z.array(turn).transform((turns) => turns.toSorted((a, b) => a.turn_index - b.turn_index)),
  /** 1시간짜리 서명 주소. 지워진 영상이거나 서명에 실패했으면 null. */
  video_url: maybe,
})
/** persona 는 코치가 그 대화에 쓴 성격이다. a·b1 교대 뒤로는 자문위원별 프롬프트 id(예: advisor-1)가 들어온다. */
const advisorSession = coachSession.extend({ actor: z.string(), advisor_hash: z.string().toLowerCase(), persona: maybe, goal: maybe })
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

export const newestFirst = (a: { created_at: string }, b: { created_at: string }) => Date.parse(b.created_at) - Date.parse(a.created_at)

/** 이름과 그 사람의 몇 번째 대화인지를 붙인다. 최신순. */
export function advisorRows(sessions: AdvisorSession[], names = advisorNames()) {
  const rows = sessions.toSorted(newestFirst).map((session) => ({
    ...session, who: names.get(session.advisor_hash) ?? `${UNKNOWN_ADVISOR} · 배우 ${session.actor}`,
    actorReplies: session.turns.filter((turn) => turn.role === 'actor').length,
  }))
  const byWho = Map.groupBy(rows, (row) => row.who)
  return rows.map((row) => ({ ...row, nth: byWho.get(row.who)!.length - byWho.get(row.who)!.indexOf(row), total: byWho.get(row.who)!.length }))
}
export type AdvisorRow = ReturnType<typeof advisorRows>[number]

export const PERSONAS = { '': '전체', a: 'A 기본', b1: 'B1 현장 연출가', own: '개인 프롬프트', none: '기록 없음' }
const personaKind = (persona: string | null) => (persona === 'a' || persona === 'b1' ? persona : persona ? 'own' : 'none')
export function personaLabel(persona: string | null): string {
  const kind = personaKind(persona)
  return kind === 'own' ? `${PERSONAS.own} · ${persona}` : kind === 'none' ? '성격 기록 없음' : PERSONAS[kind]
}

export const filterAdvisorRows = (rows: AdvisorRow[], { who, persona }: { who?: string; persona?: keyof typeof PERSONAS }): AdvisorRow[] =>
  rows.filter((row) => (!who || row.who === who) && (!persona || personaKind(row.persona) === persona))

/** 사람별 요약. 대화가 많은 순, 같으면 이름순. `rows` 는 최신순이다. */
export const advisorSummaries = (rows: AdvisorRow[]) => [...Map.groupBy(rows, (row) => row.who)]
  .map(([who, list]) => ({
    who, sessions: list.length, byPersona: Object.groupBy(list, (row) => personaKind(row.persona)),
    actorReplies: list.reduce((sum, row) => sum + row.actorReplies, 0), firstAt: list.at(-1)!.created_at, lastAt: list[0].created_at,
  }))
  .sort((a, b) => b.sessions - a.sessions || a.who.localeCompare(b.who, 'ko-KR'))
