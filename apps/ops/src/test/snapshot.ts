import type { SessionRow } from '../lib/snapshot'

const AS_OF = '2026-09-24T04:00+09:00'

export function row(partial: Partial<SessionRow>): SessionRow {
  return {
    practice_session_id: partial.practice_session_id ?? Math.random().toString(36).slice(2),
    created_at: '2026-09-23T03:00:00+00:00',
    actor: '배우 a',
    nth: 1,
    total: 1,
    is_team: false,
    platform: '앱',
    device: '안드로이드 앱',
    signup_at: '2026-09-22T00:00:00+00:00',
    status: 'analyzed',
    coach_session_id: 'c1',
    coach_status: 'closed',
    close_reason: null,
    turns_actor: 5,
    ...partial,
  }
}

export function snapshot(sessions: SessionRow[], extra: Record<string, any> = {}) {
  return {
    generated_at: '2026-09-24T10:30:00+09:00',
    sections: {
      core: { ok: true, data: { as_of: AS_OF, source: 'backup', sessions, ...extra.core } },
      ...extra.sections,
    },
  }
}
