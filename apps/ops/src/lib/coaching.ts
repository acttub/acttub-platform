/** 코칭 품질과 대화가 끝난 까닭. */
import { DAY } from './days'
import { coreClock, num, pct, realSessions, type Level, type SessionRow, type SnapshotLike } from './snapshot'

type Outcome = { label: string; level: Level }

// 서버 종료 사유와 표시 이름은 docs/specs/practice/coach.md의 구분을 따른다.
const CLOSE_REASONS = new Map<string, Outcome>([
  ['exhausted', { label: '코치가 마무리', level: 'good' }],
  ['purpose_closed', { label: '목적별 코칭 완료', level: 'good' }],
  ['input_rejected', { label: '입력 거절', level: 'warn' }],
  ['limit', { label: '턴 한도로 끝', level: 'info' }],
  ['user_ended', { label: '배우가 끝냄', level: 'info' }],
  ['system_failure', { label: '종료 응답 생성 실패', level: 'bad' }],
  ['unknown', { label: '종료 사유 불명', level: 'warn' }],
])

export const closeReasonLabel = (reason: string | null | undefined): string =>
  typeof reason === 'string' ? CLOSE_REASONS.get(reason)?.label ?? reason : ''

export function coachOutcome(row: SessionRow): Outcome {
  if (row.status === 'failed') return { label: '분석 실패', level: 'bad' }
  if (!row.coach_session_id) return { label: '대화 안 시작', level: 'warn' }
  if (row.coach_status === 'open') return { label: '대화 중 멈춤', level: 'warn' }
  return CLOSE_REASONS.get(row.close_reason ?? '')
    ?? (row.coach_status === 'closed' ? { label: '마무리', level: 'good' } : { label: row.coach_status ?? '—', level: 'info' })
}

const TURNS: [label: string, from: number, to: number][] = [['0턴', 0, 0], ['1–2턴', 1, 2], ['3–5턴', 3, 5], ['6–8턴', 6, 8], ['9턴+', 9, Infinity]]

/** 이름이 같은 것끼리 세어 많은 순으로 늘어놓는다. */
const tally = <T extends { label: string }>(rows: SessionRow[], named: (row: SessionRow) => T) =>
  Map.groupBy(rows, (row) => named(row).label).values()
    .map((group) => ({ ...named(group[0]), count: group.length })).toArray().sort((a, b) => b.count - a.count)

/** 팀을 뺀 세션의 코칭 품질. `days` 가 null 이면 전체 기간이다. */
export function deriveCoaching(snapshot: SnapshotLike, days: number | null) {
  const from = days === null ? -Infinity : coreClock(snapshot).asOfMs - days * DAY
  const rows = realSessions(snapshot).filter((row) => new Date(row.created_at).getTime() >= from)
  const talks = rows.filter((row) => row.coach_session_id)
  const turns = talks.map((row) => num(row.turns_actor)).filter((value) => value !== null)
  const closed = talks.filter((row) => row.coach_status === 'closed').length
  return {
    sessions: rows.length,
    failed: rows.filter((row) => row.status === 'failed').length,
    withCoach: talks.length,
    closed,
    stuck: talks.filter((row) => row.coach_status === 'open').length,
    closeRate: pct(closed, talks.length),
    avgTurns: turns.length ? Math.round((turns.reduce((a, b) => a + b, 0) / turns.length) * 10) / 10 : null,
    turnBuckets: TURNS.map(([label, min, max]) => ({ label, count: turns.filter((value) => value >= min && value <= max).length })),
    outcomes: tally(rows, coachOutcome),
    blockage: tally(rows, (row) => ({ label: row.blockage_kind ?? '—' })),
    recent: rows.toSorted((a, b) => b.created_at.localeCompare(a.created_at)),
  }
}
