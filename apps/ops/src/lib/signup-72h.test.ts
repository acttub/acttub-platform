import { describe, expect, it } from 'vitest'
import { deriveSignup72h } from './signup-72h'

// 아래 fixture는 운영 데이터가 아닌 테스트 전용 synthetic 데이터다.
const AS_OF = new Date('2026-10-20T12:00:00+09:00').getTime()
const core = {
  signup_rows: [
    // 10/10 가입 · 1시간 뒤 코칭 시작 → 대화 닫힘 = 시작·완료
    { actor: 'a1', signup_at: '2026-10-10T01:00:00Z', signup_client: 'app/0.1.5' },
    // 10/10 가입 · 리딩 시작했지만 멈춤 = 시작만
    { actor: 'a2', signup_at: '2026-10-10T02:00:00Z' },
    // 10/10 가입 · 73시간 뒤 첫 리딩 완료 = 72시간 밖이라 둘 다 아님
    { actor: 'a3', signup_at: '2026-10-10T03:00:00Z' },
    // 10/11 가입 · 가입만
    { actor: 'b1', signup_at: '2026-10-11T03:00:00Z' },
    // 10/19 가입(KST) · 72시간 안 지남 = 관찰 중, 챌린지 참여작 = 완료
    { actor: 'c1', signup_at: '2026-10-19T01:00:00Z', signup_client: 'app/1.0.1' },
    // 기간 밖
    { actor: 'old', signup_at: '2026-09-01T01:00:00Z' },
    // 같은 사람 두 번은 한 번만
    { actor: 'a1', signup_at: '2026-10-10T01:00:00Z' },
  ],
  activity_rows: [
    { activity_id: 'coaching:p1', actor: 'a1', feature: 'coaching', status: 'analyzed', created_at: '2026-10-10T02:00:00Z' },
    { activity_id: 'reading:r1', actor: 'a2', feature: 'reading', status: 'stopped', created_at: '2026-10-11T02:00:00Z' },
    { activity_id: 'reading:r2', actor: 'a3', feature: 'reading', status: 'completed', created_at: '2026-10-13T04:00:00Z' },
    { activity_id: 'challenge:e1', actor: 'c1', feature: 'challenge', status: 'submitted', created_at: '2026-10-19T02:00:00Z' },
    { activity_id: 'reading:r9', actor: 'old', feature: 'reading', status: 'completed', created_at: '2026-09-01T02:00:00Z' },
  ],
  sessions: [{ practice_session_id: 'p1', coach_status: 'closed' }],
}

describe('deriveSignup72h', () => {
  it('가입일별로 72시간 안 시작·완료를 세고, 관찰 중인 날은 합계에서 뺀다', () => {
    const r = deriveSignup72h(core, { from: '2026-10-01', to: '2026-10-20', asOfMs: AS_OF })
    expect(r.status).toBe('ready')
    if (r.status !== 'ready') return
    expect(r.rows.map((x) => x.day)).toEqual(['2026-10-19', '2026-10-11', '2026-10-10'])
    expect(r.rows[2]).toEqual({ day: '2026-10-10', signups: 3, started: 2, completed: 1, pending: 0 })
    expect(r.rows[1]).toEqual({ day: '2026-10-11', signups: 1, started: 0, completed: 0, pending: 0 })
    expect(r.rows[0]).toEqual({ day: '2026-10-19', signups: 1, started: 1, completed: 1, pending: 1 })
    expect(r.total).toEqual({ days: 2, signups: 4, started: 2, completed: 1, from: '2026-10-10', to: '2026-10-11' })
  })

  it('버전을 주면 그 앱 버전으로 가입한 사람만 센다', () => {
    const r = deriveSignup72h(core, { from: '2026-10-01', to: '2026-10-20', asOfMs: AS_OF, version: '0.1.5' })
    if (r.status !== 'ready') throw new Error('not ready')
    expect(r.rows).toEqual([{ day: '2026-10-10', signups: 1, started: 1, completed: 1, pending: 0 }])
  })

  it('원장이 없으면 이유를 돌려준다', () => {
    expect(deriveSignup72h(null, { from: '2026-10-01', to: '2026-10-20', asOfMs: AS_OF }).status).toBe('unavailable')
    expect(deriveSignup72h({ signup_rows: [] }, { from: '2026-10-01', to: '2026-10-20', asOfMs: AS_OF }).status).toBe('unavailable')
  })
})
