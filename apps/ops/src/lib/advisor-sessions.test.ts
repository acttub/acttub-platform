import { describe, expect, it } from 'vitest'
import { advisorPayload, advisorRows, advisorSummaries, filterAdvisorRows, personaLabel } from './advisor-sessions'
import { UNKNOWN_ADVISOR } from './people'

const H1 = 'a'.repeat(64)
const H1B = 'b'.repeat(64)
const H2 = 'c'.repeat(64)
const HX = 'd'.repeat(64)

const names = new Map([[H1, '가나'], [H1B, '가나'], [H2, '다라']])

function session(id: string, at: string, hash: string, persona: string | null, actorTurns = 1) {
  return {
    coach_session_id: id,
    created_at: at,
    actor: id.slice(0, 8).padEnd(8, '0'),
    advisor_hash: hash,
    persona,
    status: 'closed',
    close_reason: 'gap_stated',
    situation: '상황',
    character_context: null,
    subtext: null,
    goal: null,
    video_url: null,
    turns: [
      { turn_index: 0, role: 'ai', text: '질문' },
      ...Array.from({ length: actorTurns }, (_, index) => ({ turn_index: index + 1, role: 'actor', text: '답' })),
    ],
  }
}

describe('advisorPayload', () => {
  it('normalizes turns order and null fields', () => {
    const parsed = advisorPayload.parse({
      advisor_accounts: 13,
      sessions: [{
        ...session('s1', '2026-10-10T01:00:00Z', H1.toUpperCase(), null),
        turns: [{ turn_index: 2, role: 'actor', text: '나중' }, { turn_index: 0, role: 'ai', text: null }],
      }],
    })
    expect(parsed.advisor_accounts).toBe(13)
    expect(parsed.sessions[0]).toMatchObject({ advisor_hash: H1, video_url: null, subtext: null })
    expect(parsed.sessions[0].turns).toEqual([{ turn_index: 0, role: 'ai', text: '' }, { turn_index: 2, role: 'actor', text: '나중' }])
  })

  it('keeps the signed video url when the core sends one', () => {
    const row = { ...session('s9', '2026-10-13T01:00:00Z', H1, 'a'), video_url: 'https://signed.test/v.mp4' }
    expect(advisorPayload.parse({ advisor_accounts: 1, sessions: [row] }).sessions[0].video_url).toBe('https://signed.test/v.mp4')
  })

  it('throws instead of showing an empty list when the shape is wrong', () => {
    for (const bad of [{}, { sessions: [{ coach_session_id: 'x' }] }]) expect(advisorPayload.safeParse(bad).success).toBe(false)
  })
})

describe('advisorRows and summaries', () => {
  const rows = advisorRows([
    session('s3', '2026-10-11T00:00:00Z', H1B, 'b1', 3),
    session('s1', '2026-10-09T00:00:00Z', H1, null, 1),
    session('s2', '2026-10-10T00:00:00Z', H2, 'a', 2),
    session('s4', '2026-10-12T00:00:00Z', HX, 'a', 0),
    session('s5', '2026-10-13T00:00:00Z', H2, 'advisor-2', 1),
  ], names)

  it('lists newest first and counts sessions per person across their accounts', () => {
    expect(rows.map((row) => row.coach_session_id)).toEqual(['s5', 's4', 's3', 's2', 's1'])
    const s3 = rows.find((row) => row.coach_session_id === 's3')!
    expect(s3.who).toBe('가나')
    expect([s3.nth, s3.total]).toEqual([2, 2])
    expect(rows.find((row) => row.coach_session_id === 's1')!.nth).toBe(1)
    expect(s3.actorReplies).toBe(3)
  })

  it('labels hashes missing from the list without hiding them', () => {
    expect(rows[1].who).toBe(`${UNKNOWN_ADVISOR} · 배우 s4000000`)
  })

  it('summarizes persona split and reply totals per person', () => {
    const summary = advisorSummaries(rows)
    expect(summary[0]).toMatchObject({
      who: '가나', sessions: 2, actorReplies: 4, byPersona: { b1: [{ who: '가나' }], none: [{ who: '가나' }] },
      firstAt: '2026-10-09T00:00:00Z', lastAt: '2026-10-11T00:00:00Z',
    })
    expect(summary.find((item) => item.who === '다라')).toMatchObject({ sessions: 2, byPersona: { a: [{ who: '다라' }], own: [{ who: '다라' }] } })
  })

  it('filters by person and persona', () => {
    expect(filterAdvisorRows(rows, { who: '가나' }).map((row) => row.coach_session_id)).toEqual(['s3', 's1'])
    expect(filterAdvisorRows(rows, { persona: 'b1' }).map((row) => row.coach_session_id)).toEqual(['s3'])
    expect(filterAdvisorRows(rows, { persona: 'none' }).map((row) => row.coach_session_id)).toEqual(['s1'])
    expect(filterAdvisorRows(rows, { persona: 'own' }).map((row) => row.coach_session_id)).toEqual(['s5'])
    expect(filterAdvisorRows(rows, { persona: 'a' }).map((row) => row.coach_session_id)).toEqual(['s4', 's2'])
  })
})

describe('personaLabel', () => {
  it('reads the two personas and a missing record', () => {
    expect(personaLabel('a')).toBe('A 기본')
    expect(personaLabel('b1')).toBe('B1 현장 연출가')
    expect(personaLabel(null)).toBe('성격 기록 없음')
    expect(personaLabel('advisor-1')).toBe('개인 프롬프트 · advisor-1')
  })
})
