/** 코칭 품질과 대화가 끝난 까닭. */
import { DAY } from './days'
import { coreClock, dataOf, num, pct, realSessions, type Level, type SessionRow, type SnapshotLike } from './snapshot'

// 서버 종료 사유와 표시 이름은 docs/specs/practice/coach.md의 구분을 따른다.
const CLOSE_REASONS = new Map<string, { label: string; level: Level }>([
  ['exhausted', { label: '코치가 마무리', level: 'good' }],
  ['purpose_closed', { label: '목적별 코칭 완료', level: 'good' }],
  ['input_rejected', { label: '입력 거절', level: 'warn' }],
  ['limit', { label: '턴 한도로 끝', level: 'info' }],
  ['user_ended', { label: '배우가 끝냄', level: 'info' }],
  ['system_failure', { label: '종료 응답 생성 실패', level: 'bad' }],
  ['unknown', { label: '종료 사유 불명', level: 'warn' }],
])

export function closeReasonLabel(reason: string | null | undefined): string {
  if (typeof reason !== 'string') return ''
  return CLOSE_REASONS.get(reason)?.label ?? reason
}

export function coachOutcome(row: SessionRow): { label: string; level: Level } {
  if (row.status === 'failed') return { label: '분석 실패', level: 'bad' }
  if (!row.coach_session_id) return { label: '대화 안 시작', level: 'warn' }
  if (row.coach_status === 'open') return { label: '대화 중 멈춤', level: 'warn' }
  const reason = CLOSE_REASONS.get(row.close_reason ?? '')
  if (reason) return { ...reason }
  if (row.coach_status === 'closed') return { label: '마무리', level: 'good' }
  return { label: row.coach_status ?? '—', level: 'info' }
}

export function deriveCoaching(snapshot: SnapshotLike, days: number | null) {
  const clock = coreClock(snapshot)
  const from = days === null ? -Infinity : clock.asOfMs - days * DAY
  const rows = realSessions(snapshot).filter((row) => new Date(row.created_at).getTime() >= from)
  const outcomes = new Map<string, { label: string; level: Level; count: number }>()
  for (const row of rows) {
    const outcome = coachOutcome(row)
    const hit = outcomes.get(outcome.label)
    if (hit) hit.count++
    else outcomes.set(outcome.label, { ...outcome, count: 1 })
  }
  const withCoach = rows.filter((row) => row.coach_session_id)
  const turns = withCoach.map((row) => num(row.turns_actor)).filter((value): value is number => value !== null)
  const buckets = [
    { label: '0턴', test: (n: number) => n === 0 },
    { label: '1–2턴', test: (n: number) => n >= 1 && n <= 2 },
    { label: '3–5턴', test: (n: number) => n >= 3 && n <= 5 },
    { label: '6–8턴', test: (n: number) => n >= 6 && n <= 8 },
    { label: '9턴+', test: (n: number) => n >= 9 },
  ].map((bucket) => ({ label: bucket.label, count: turns.filter(bucket.test).length }))
  const closed = withCoach.filter((row) => row.coach_status === 'closed').length
  const stuck = withCoach.filter((row) => row.coach_status === 'open').length
  const blockage = new Map<string, number>()
  for (const row of rows) {
    const key = row.blockage_kind ?? '—'
    blockage.set(key, (blockage.get(key) ?? 0) + 1)
  }
  const core = dataOf(snapshot, 'core')
  const gap = core?.gap_stated ?? null
  return {
    sessions: rows.length,
    analyzed: rows.filter((row) => row.status === 'analyzed').length,
    failed: rows.filter((row) => row.status === 'failed').length,
    withCoach: withCoach.length,
    closed,
    stuck,
    closeRate: pct(closed, withCoach.length),
    avgTurns: turns.length ? Math.round((turns.reduce((a, b) => a + b, 0) / turns.length) * 10) / 10 : null,
    turnBuckets: buckets,
    outcomes: [...outcomes.values()].sort((a, b) => b.count - a.count),
    blockage: [...blockage.entries()].map(([label, count]) => ({ label, count })).sort((a, b) => b.count - a.count),
    selfSentence: gap ? { h24: num(gap.h24), d7: num(gap.d7), all: num(gap.all) } : null,
    recent: rows.slice().sort((a, b) => b.created_at.localeCompare(a.created_at)),
  }
}
