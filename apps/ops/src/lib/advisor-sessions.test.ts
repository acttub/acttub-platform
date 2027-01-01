import { describe, expect, it } from 'vitest'
import { advisorPayload, personaWord } from './advisor-sessions'

const H1 = 'a'.repeat(64)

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

describe('자문단 대화 응답', () => {
  it('말을 순서대로 놓고 빈 칸은 null 로 읽는다', () => {
    const parsed = advisorPayload.parse({
      advisor_accounts: 13,
      sessions: [{
        ...session('s1', '2026-10-10T01:00:00Z', H1.toUpperCase(), null),
        turns: [{ turn_index: 2, role: 'actor', text: '나중' }, { turn_index: 0, role: 'ai', text: null }],
      }],
    })
    expect(parsed.advisor_accounts).toBe(13)
    expect(parsed.sessions[0]).toMatchObject({ advisor_hash: H1, video_url: null, goal: null })
    expect(parsed.sessions[0].turns).toEqual([{ turn_index: 0, role: 'ai', text: '' }, { turn_index: 2, role: 'actor', text: '나중' }])
  })

  it('영상 주소가 오면 그대로 둔다', () => {
    const row = { ...session('s9', '2026-10-13T01:00:00Z', H1, 'a'), video_url: 'https://signed.test/v.mp4' }
    expect(advisorPayload.parse({ advisor_accounts: 1, sessions: [row] }).sessions[0].video_url).toBe('https://signed.test/v.mp4')
  })

  it('모양이 다르면 빈 목록으로 읽지 않는다', () => {
    for (const bad of [{}, { sessions: [{ coach_session_id: 'x' }] }]) expect(advisorPayload.safeParse(bad).success).toBe(false)
  })
})

it('코치의 성격을 짧게 부른다', () => {
  expect(['a', 'b1', 'advisor-3', null].map(personaWord)).toEqual(['성격 A', '성격 B1', '전용 성격', null])
})
