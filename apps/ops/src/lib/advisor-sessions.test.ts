import { describe, expect, it, vi } from 'vitest'
import { advisorsJson } from './private-data'
import {
  UNKNOWN_ADVISOR,
  advisorNames,
  advisorRows,
  advisorSummaries,
  filterAdvisorRows,
  parseAdvisorPayload,
  personaLabel,
} from './advisor-sessions'

const H1 = 'a'.repeat(64)
const H1B = 'b'.repeat(64)
const H2 = 'c'.repeat(64)
const HX = 'd'.repeat(64)

const names = advisorNames({
  advisors: [
    { name: '가나', hashes: [H1, H1B.toUpperCase()] },
    { name: '다라', hashes: [H2, 'not-a-hash'] },
    { name: '', hashes: [HX] },
  ],
})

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
    goal: null,
    video_url: null,
    turns: [
      { turn_index: 0, role: 'ai', text: '질문' },
      ...Array.from({ length: actorTurns }, (_, index) => ({ turn_index: index + 1, role: 'actor', text: '답' })),
    ],
  }
}

describe('advisorNames', () => {
  it('maps every valid hash to its name and drops malformed rows', () => {
    expect(names.get(H1)).toBe('가나')
    expect(names.get(H1B)).toBe('가나')
    expect(names.get(H2)).toBe('다라')
    expect(names.has(HX)).toBe(false)
    expect(names.size).toBe(3)
  })

  it('reads names from OPS_ADVISORS at request time', () => {
    vi.stubEnv('OPS_ADVISORS', JSON.stringify({ advisors: [{ name: '가나', hashes: [H1] }, { name: '다라', hashes: [H2] }] }))
    const fromEnv = advisorNames(advisorsJson())
    vi.unstubAllEnvs()
    expect(fromEnv.get(H1)).toBe('가나')
    expect(fromEnv.get(H2)).toBe('다라')
    expect(fromEnv.size).toBe(2)
  })
})

describe('parseAdvisorPayload', () => {
  it('normalizes turns order and null fields', () => {
    const parsed = parseAdvisorPayload({
      advisor_accounts: 13,
      sessions: [{
        ...session('s1', '2026-10-10T01:00:00Z', H1.toUpperCase(), null),
        turns: [{ turn_index: 2, role: 'actor', text: '나중' }, { turn_index: 0, role: 'ai', text: null }],
      }],
    })
    expect(parsed.advisorAccounts).toBe(13)
    expect(parsed.sessions[0].advisor_hash).toBe(H1)
    expect(parsed.sessions[0].video_url).toBeNull()
    expect(parsed.sessions[0].turns).toEqual([
      { turn_index: 0, role: 'ai', text: '' },
      { turn_index: 2, role: 'actor', text: '나중' },
    ])
  })

  it('keeps the signed video url when the core sends one', () => {
    const parsed = parseAdvisorPayload({
      advisor_accounts: 1,
      sessions: [{ ...session('s9', '2026-10-13T01:00:00Z', H1, 'a'), video_url: 'https://signed.test/v.mp4' }],
    })
    expect(parsed.sessions[0].video_url).toBe('https://signed.test/v.mp4')
  })

  it('throws instead of showing an empty list when the shape is wrong', () => {
    expect(() => parseAdvisorPayload({})).toThrow()
    expect(() => parseAdvisorPayload({ sessions: [{ coach_session_id: 'x' }] })).toThrow()
  })
})

describe('advisorRows and summaries', () => {
  const rows = advisorRows([
    session('s3', '2026-10-11T00:00:00Z', H1B, 'b1', 3),
    session('s1', '2026-10-09T00:00:00Z', H1, null, 1),
    session('s2', '2026-10-10T00:00:00Z', H2, 'a', 2),
    session('s4', '2026-10-12T00:00:00Z', HX, 'a', 0),
    session('s5', '2026-10-13T00:00:00Z', H2, 'cho-taemin', 1),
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
      who: '가나', sessions: 2, personaA: 0, personaB1: 1, personaOwn: 0, personaNone: 1, actorReplies: 4,
      firstAt: '2026-10-09T00:00:00Z', lastAt: '2026-10-11T00:00:00Z',
    })
    expect(summary.find((item) => item.who === '다라')).toMatchObject({ sessions: 2, personaA: 1, personaOwn: 1 })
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
    expect(personaLabel('park-seunga')).toBe('개인 프롬프트 · park-seunga')
  })
})
