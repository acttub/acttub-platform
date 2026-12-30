/**
 * /ops/sessions 가 보일 코칭 대화를 모은다. 원문은 저장하지 않고 볼 때마다 운영 API 에서 받는다.
 * 운영 API 는 최근 50건만 주고 누구인지 알리지 않는다. 그래서 저장본의 세션 행(가명, 전체 기간)에서
 * 조건에 맞는 세션을 골라 id 로 더 받고 가명을 붙인다. 저장본에는 가명만 있고 이메일이나 user_id 는 없다.
 */
import { MAX_SESSIONS, newestFirst, readAdvisorSessions, readCoachSessions, type AdvisorSession, type CoachSession } from './advisor-sessions'
import { readSnapshot } from './ops-data'
import { loadPeople } from './people'
import { load } from './schema'
import { actorOptions, hasSessionFilters, matchesQuery, matchesSessionFilters, parseSessionFilters } from './session-filters'

type SnapshotRow = { coach_session_id: string; actor: string; created_at: string; is_team?: boolean; turns_actor?: number; turns_ai?: number }
type Seat = { actor: string; nth?: number; total?: number; device?: string }

const idsOf = (rows: { coach_session_id: string }[]) => new Set(rows.map((row) => row.coach_session_id))

export async function coachSessionPage(params: URLSearchParams) {
  const wanted = params.get('session')
  const filters = parseSessionFilters(params)
  const filtering = !wanted && hasSessionFilters(filters)
  const limit = wanted || filtering ? MAX_SESSIONS : Math.min(MAX_SESSIONS, Math.max(1, Number(params.get('limit')) || 10))
  const [{ snapshot }, { people, ...errors }, recent] = await Promise.all([
    readSnapshot(true),
    loadPeople({ advisors: !wanted }),
    load(() => readCoachSessions(wanted ? { limit: MAX_SESSIONS, ids: [wanted] } : { limit }), '세션을 읽지 못했습니다.'),
  ])

  const core = snapshot.sections.core.data
  const all: SnapshotRow[] = core?.sessions ?? []
  for (const row of all) if (row.is_team) people.teamActors.add(row.actor)
  const rows = all.filter((row) => row.coach_session_id)
  // 최근 200건은 session_actors 가 몇 번째 세션인지까지 알려 준다.
  const seats = new Map<string, Seat>([...rows, ...(core?.session_actors ?? [])].map((row) => [row.coach_session_id, row]))

  // 자문단을 찾을 때만 자문단 API(최근 200건)를 더한다. 기본 목록의 순서는 그대로 둔다.
  const findsAdvisor = filters.group === 'advisor'
    || (filters.query && people.advisorActors.keys().some((actor) => matchesQuery({ actor }, filters.query, people)))
  const history = filtering && findsAdvisor ? await load(readAdvisorSessions, '자문단 대화를 읽지 못했습니다.') : null
  const advised: AdvisorSession[] = history?.data?.sessions ?? []
  for (const row of advised) if (!seats.has(row.coach_session_id)) seats.set(row.coach_session_id, { actor: `배우 ${row.actor.toLowerCase()}` })
  const actorOf = (id: string) => seats.get(id)?.actor ?? null

  let sessions: CoachSession[] = recent.data ?? []
  let error = recent.error
  if (wanted) {
    sessions = sessions.filter((item) => item.coach_session_id === wanted)
    if (!error && !sessions.length) error = `이 세션을 찾지 못했다 — ${wanted}`
  }
  const unlisted = idsOf([...sessions, ...advised]).difference(idsOf(rows))
  const choices = actorOptions([...rows, ...[...unlisted].map((id) => ({ actor: actorOf(id) }))], people)

  let older: CoachSession[] = []
  let truncated = false
  if (filtering && !error) {
    const seen = idsOf(sessions)
    const matching = rows.filter((row) => !seen.has(row.coach_session_id)
      && matchesSessionFilters({ ...row, turns: Number(row.turns_actor ?? 0) + Number(row.turns_ai ?? 0) }, filters, people)).sort(newestFirst)
    truncated = matching.length > MAX_SESSIONS
    const ids = matching.slice(0, MAX_SESSIONS).map((row) => row.coach_session_id)
    const found = ids.length ? await load(() => readCoachSessions({ limit: MAX_SESSIONS, ids }), '응답을 읽지 못했습니다.') : null
    if (found?.error) error = `예전 세션을 못 받았다 — ${found.error}`
    older = found?.data ?? []
    const known = idsOf([...sessions, ...older])
    sessions = [...sessions, ...older, ...(error ? [] : advised.filter((row) => !known.has(row.coach_session_id)))]
      .filter((item) => matchesSessionFilters({ actor: actorOf(item.coach_session_id), created_at: item.created_at, turns: item.turns.length }, filters, people))
      .sort(newestFirst)
  }
  return {
    wanted, filters, filtering, limit, sessions, error, olderCount: older.length, truncated, historyError: history?.error, people, ...errors,
    seats, choices, generatedAt: snapshot.generated_at,
  }
}
