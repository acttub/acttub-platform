import { afterEach, describe, expect, it, vi } from 'vitest'
import { advisorsJson, teamActorsJson } from './private-data'

afterEach(() => vi.unstubAllEnvs())

describe('사람 목록 환경변수', () => {
  it('없으면 변수 이름을 담아 던진다', () => {
    vi.stubEnv('OPS_TEAM_ACTORS', '')
    vi.stubEnv('OPS_ADVISORS', '')
    expect(() => teamActorsJson()).toThrow('OPS_TEAM_ACTORS')
    expect(() => advisorsJson()).toThrow('OPS_ADVISORS')
  })

  it('빈 배열을 적으면 빈 목록이다', () => {
    vi.stubEnv('OPS_TEAM_ACTORS', '{"actors":[]}')
    vi.stubEnv('OPS_ADVISORS', '{"advisors":[]}')
    expect(teamActorsJson()).toEqual({ actors: [] })
    expect(advisorsJson()).toEqual({ advisors: [] })
  })

  it('예전 파일과 같은 모양의 JSON 한 줄을 그대로 읽는다', () => {
    const team = { actors: [{ actor: 'aaaaaaaa', who: '테스트 계정 가' }, { actor: 'bbbbbbbb', who: '테스트 계정 나' }] }
    const advisors = { advisors: [{ name: '자문 가', hashes: ['a'.repeat(64)] }] }
    vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify(team))
    vi.stubEnv('OPS_ADVISORS', JSON.stringify(advisors))
    expect(teamActorsJson()).toEqual(team)
    expect(advisorsJson()).toEqual(advisors)
  })

  it('JSON 이 아니거나 목록이 배열이 아니면 변수 이름을 담아 던진다', () => {
    vi.stubEnv('OPS_TEAM_ACTORS', 'aaaaaaaa,bbbbbbbb')
    expect(() => teamActorsJson()).toThrow('OPS_TEAM_ACTORS')
    vi.stubEnv('OPS_TEAM_ACTORS', '{"actors":"aaaaaaaa"}')
    expect(() => teamActorsJson()).toThrow('OPS_TEAM_ACTORS')
    vi.stubEnv('OPS_ADVISORS', '{"advisors":')
    expect(() => advisorsJson()).toThrow('OPS_ADVISORS')
    vi.stubEnv('OPS_ADVISORS', '[]')
    expect(() => advisorsJson()).toThrow('OPS_ADVISORS')
  })
})
