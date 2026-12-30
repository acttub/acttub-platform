/**
 * 활동 원장(activity_rows) 한 행이 "완료"인지 — 광고 가입 섹션과 그로스 퍼널이 같은 규칙을 쓴다.
 *
 * 기능마다 status 의 뜻이 다르다.
 * - 코칭: activity_rows.status 는 연습 세션 분석 상태(analyzed)라 대화를 끝냈는지 알 수 없다.
 *   activity_id(`coaching:<practice_session_id>`)로 sessions 를 찾아 코치 대화가 닫혔으면(coach_status=closed) 완료다.
 *   SQL 퍼널의 '대화 마무리' 칸과 같은 정의다.
 * - 리딩: completed 면 완료다(stopped·in_progress·failed 는 아니다).
 * - 챌린지: 참여작이 남아 있으면(삭제 제외 — 원장이 이미 뺀다) 제출 완료다.
 */

export type CompletionInput = { activity_id?: unknown; feature?: unknown; status?: unknown }

const text = (value: unknown): string | null =>
  typeof value === 'string' && value.trim() ? value.trim() : null

export function buildActivityCompletion(core: unknown): (activity: CompletionInput) => boolean {
  const record = core && typeof core === 'object' ? (core as Record<string, unknown>) : null
  const closedSessions = new Set<string>()
  for (const raw of Array.isArray(record?.sessions) ? (record!.sessions as unknown[]) : []) {
    const session = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const id = text(session?.practice_session_id)
    if (id && text(session?.coach_status) === 'closed') closedSessions.add(id)
  }
  return (activity) => {
    const feature = text(activity.feature)
    const status = (text(activity.status) ?? '').toLowerCase()
    if (feature === 'coaching') {
      const id = text(activity.activity_id)
      return !!id && id.startsWith('coaching:') && closedSessions.has(id.slice('coaching:'.length))
    }
    if (feature === 'reading') return status === 'completed'
    if (feature === 'challenge') return status !== 'deleted'
    return false
  }
}

/** 활동 원장을 사람별로 묶는다. 가명이 없는 행은 뺀다. */
export function groupActivities(rows: unknown[]): Map<string, Record<string, unknown>[]> {
  const byActor = new Map<string, Record<string, unknown>[]>()
  for (const raw of rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (!item || !actor) continue
    const list = byActor.get(actor)
    if (list) list.push(item)
    else byActor.set(actor, [item])
  }
  return byActor
}
