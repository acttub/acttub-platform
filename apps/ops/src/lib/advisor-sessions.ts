/**
 * 자문단 기록(/ops/advisors, SOMA-622).
 *
 * 운영 API `GET /v2/admin/advisor-sessions` 가 자문위원 계정의 코치 대화만 준다. 응답의 사람 표시는
 * 가명(actor)과 자문위원 목록 해시(advisor_hash)뿐이다.
 * 한 사람이 계정을 둘 쓸 수 있어서(가입 주소 후보가 여럿) 회차는 이름 기준으로 센다.
 *
 * persona 는 코치가 그 대화에 쓴 성격이다. A/B1 교대(a·b1) 뒤로 자문위원별 개인 프롬프트로 바뀌어
 * 사람 id(예: park-seunga)가 들어온다. a·b1 만 가정하지 않는다.
 */
import { acttubApiUrl } from './env'

export type AdvisorTurn = { turn_index: number; role: string; text: string }

export type AdvisorSession = {
  coach_session_id: string
  created_at: string
  actor: string
  advisor_hash: string
  persona: string | null
  status: string | null
  close_reason: string | null
  situation: string | null
  character_context: string | null
  goal: string | null
  turns: AdvisorTurn[]
  /** 1시간 재생 주소. 지워진 영상·서명 실패·옛 응답이면 null. */
  video_url: string | null
}

export type AdvisorPayload = { sessions: AdvisorSession[]; advisorAccounts: number }

export type AdvisorRow = AdvisorSession & {
  /** 이름. 표에 없는 해시면 '미등록 자문위원'. */
  who: string
  /** 같은 사람 안에서 몇 번째 대화인지(오래된 것부터 1). */
  nth: number
  /** 같은 사람의 전체 대화 수. */
  total: number
  actorReplies: number
}

export type AdvisorSummary = {
  who: string
  sessions: number
  personaA: number
  personaB1: number
  /** 자문위원별 개인 프롬프트(a·b1 이 아닌 id). */
  personaOwn: number
  personaNone: number
  actorReplies: number
  firstAt: string
  lastAt: string
}

export const UNKNOWN_ADVISOR = '미등록 자문위원'

function text(value: unknown): string | null {
  return typeof value === 'string' ? value : null
}

/** 응답 모양이 다르면 0건으로 보이지 않게 던진다 — 화면이 사유를 적는다. */
export function parseAdvisorPayload(payload: unknown): AdvisorPayload {
  const value = payload as any
  if (!value || typeof value !== 'object' || !Array.isArray(value.sessions)) {
    throw new Error('운영 API advisor-sessions 응답에 sessions 가 없다')
  }
  const sessions: AdvisorSession[] = []
  for (const raw of value.sessions) {
    if (!raw || typeof raw.coach_session_id !== 'string' || typeof raw.created_at !== 'string'
      || typeof raw.actor !== 'string' || typeof raw.advisor_hash !== 'string') {
      throw new Error('운영 API advisor-sessions 응답 형식이 예상과 다르다')
    }
    sessions.push({
      coach_session_id: raw.coach_session_id,
      created_at: raw.created_at,
      actor: raw.actor,
      advisor_hash: raw.advisor_hash.toLowerCase(),
      persona: text(raw.persona),
      status: text(raw.status),
      close_reason: text(raw.close_reason),
      situation: text(raw.situation),
      character_context: text(raw.character_context),
      goal: text(raw.goal),
      turns: Array.isArray(raw.turns)
        ? raw.turns
          .filter((turn: any) => turn && typeof turn.role === 'string')
          .map((turn: any) => ({
            turn_index: Number(turn.turn_index) || 0,
            role: turn.role,
            text: typeof turn.text === 'string' ? turn.text : '',
          }))
          .sort((a: AdvisorTurn, b: AdvisorTurn) => a.turn_index - b.turn_index)
        : [],
      video_url: text(raw.video_url),
    })
  }
  const accounts = Number(value.advisor_accounts)
  return { sessions, advisorAccounts: Number.isFinite(accounts) ? accounts : 0 }
}

export function advisorNames(json: unknown): Map<string, string> {
  const names = new Map<string, string>()
  const advisors = Array.isArray((json as any)?.advisors) ? (json as any).advisors : []
  for (const advisor of advisors) {
    const name = typeof advisor?.name === 'string' ? advisor.name.trim() : ''
    if (!name || !Array.isArray(advisor.hashes)) continue
    for (const hash of advisor.hashes) {
      const key = String(hash ?? '').trim().toLowerCase()
      if (/^[0-9a-f]{64}$/.test(key)) names.set(key, name)
    }
  }
  return names
}

function time(value: string): number {
  const parsed = new Date(value).getTime()
  return Number.isNaN(parsed) ? 0 : parsed
}

/** 이름·회차를 붙인다. 결과는 최신순이다. */
export function advisorRows(sessions: AdvisorSession[], names: Map<string, string>): AdvisorRow[] {
  const whoOf = (session: AdvisorSession) => names.get(session.advisor_hash)
    ?? `${UNKNOWN_ADVISOR} · 배우 ${session.actor}`
  const oldestFirst = [...sessions].sort((a, b) => time(a.created_at) - time(b.created_at)
    || a.coach_session_id.localeCompare(b.coach_session_id))
  const counts = new Map<string, number>()
  const nth = new Map<string, number>()
  for (const session of oldestFirst) {
    const who = whoOf(session)
    const next = (counts.get(who) ?? 0) + 1
    counts.set(who, next)
    nth.set(session.coach_session_id, next)
  }
  return oldestFirst
    .map((session) => {
      const who = whoOf(session)
      return {
        ...session,
        who,
        nth: nth.get(session.coach_session_id) ?? 0,
        total: counts.get(who) ?? 0,
        actorReplies: session.turns.filter((turn) => turn.role === 'actor').length,
      }
    })
    .reverse()
}

/** 사람별 요약. 대화가 많은 순, 같으면 이름순. */
export function advisorSummaries(rows: AdvisorRow[]): AdvisorSummary[] {
  const byWho = new Map<string, AdvisorSummary>()
  for (const row of rows) {
    const current = byWho.get(row.who) ?? {
      who: row.who, sessions: 0, personaA: 0, personaB1: 0, personaOwn: 0, personaNone: 0, actorReplies: 0,
      firstAt: row.created_at, lastAt: row.created_at,
    }
    current.sessions += 1
    if (row.persona === 'a') current.personaA += 1
    else if (row.persona === 'b1') current.personaB1 += 1
    else if (row.persona) current.personaOwn += 1
    else current.personaNone += 1
    current.actorReplies += row.actorReplies
    if (time(row.created_at) < time(current.firstAt)) current.firstAt = row.created_at
    if (time(row.created_at) > time(current.lastAt)) current.lastAt = row.created_at
    byWho.set(row.who, current)
  }
  return [...byWho.values()].sort((a, b) => b.sessions - a.sessions || a.who.localeCompare(b.who, 'ko-KR'))
}

export type AdvisorFilter = { who?: string; persona?: 'a' | 'b1' | 'own' | 'none' | '' }

export function filterAdvisorRows(rows: AdvisorRow[], filter: AdvisorFilter): AdvisorRow[] {
  return rows.filter((row) => {
    if (filter.who && row.who !== filter.who) return false
    if (filter.persona === 'a' && row.persona !== 'a') return false
    if (filter.persona === 'b1' && row.persona !== 'b1') return false
    if (filter.persona === 'own' && (!row.persona || row.persona === 'a' || row.persona === 'b1')) return false
    if (filter.persona === 'none' && row.persona) return false
    return true
  })
}

export function personaLabel(persona: string | null): string {
  if (persona === 'a') return 'A 기본'
  if (persona === 'b1') return 'B1 현장 연출가'
  return persona ? `개인 프롬프트 · ${persona}` : '성격 기록 없음'
}

/**
 * 자문위원 가명('배우 xxxxxxxx') → 이름. 세션 필터(/ops/sessions, /ops/session-rows)가 자문단/일반을 가를 때 쓴다.
 * 응답의 actor 는 8자리만 오므로 화면 가명 모양으로 맞춘다. 표에 없는 해시는 '미등록 자문위원'.
 */
export function advisorActorNames(sessions: AdvisorSession[], names: Map<string, string>): Map<string, string> {
  const actors = new Map<string, string>()
  for (const session of sessions) {
    const actor = `배우 ${session.actor.replace(/^배우\s*/, '').toLowerCase()}`
    if (!actors.has(actor)) actors.set(actor, names.get(session.advisor_hash) ?? UNKNOWN_ADVISOR)
  }
  return actors
}

/** 운영 API 에서 자문단 대화를 받는다. 실패는 던지지 않고 error 로 돌려준다 — 부르는 화면이 사유를 적는다. */
export async function loadAdvisorSessions(token: string | undefined | null, limit = 200): Promise<{ sessions: AdvisorSession[]; error: string | null }> {
  if (!token) return { sessions: [], error: 'ACTTUB_ADMIN_TOKEN 환경변수가 없다' }
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 15_000)
  try {
    const res = await fetch(acttubApiUrl(`/v2/admin/advisor-sessions?limit=${limit}`), {
      headers: { Authorization: `Bearer ${token}` },
      signal: controller.signal,
    })
    if (!res.ok) throw new Error(`자문단 API HTTP ${res.status}`)
    return { sessions: parseAdvisorPayload(await res.json()).sessions, error: null }
  } catch (error) {
    const message = error instanceof Error
      ? (error.name === 'AbortError' ? '자문단 API 15초 초과' : error.message)
      : String(error)
    return { sessions: [], error: message }
  } finally {
    clearTimeout(timer)
  }
}
