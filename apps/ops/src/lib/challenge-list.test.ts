import { describe, expect, it, vi } from 'vitest'
import { challengeHostLabel, parseChallengeList, readChallengeList, type ChallengeListRow } from './challenge-list'

const row: ChallengeListRow = {
  id: '00112233-4455-6677-8899-aabbccddeeff',
  line: '내가 먼저 말했어야 했는데, 미안해.',
  work: '액터브 이번 주 대사 #1',
  character: null,
  origin: 'member',
  host_actor: '1234abcd',
  host_is_team: true,
  duration_days: 7,
  featured_on: null,
  starts_at: '2026-10-07T05:00:00Z',
  ends_at: '2026-10-14T05:00:00Z',
  state: 'active',
  moderation: 'visible',
  entries: 3,
  public_entries: 2,
  outside_entries: 1,
  likes: 5,
  outside_likes: 3,
}

describe('챌린지 목록', () => {
  it('올바른 응답만 받고, 한 줄이라도 틀리면 빈 목록으로 바꾸지 않는다', () => {
    expect(parseChallengeList({ challenges: [row], count: 1 })).toEqual({ challenges: [row], count: 1 })
    expect(parseChallengeList({ challenges: [{ ...row, state: 'live' }], count: 1 })).toBe(null)
    expect(parseChallengeList({ challenges: [{ ...row, host_actor: 'user@example.com' }], count: 1 })).toBe(null)
    expect(parseChallengeList({ challenges: [row], count: 0 })).toBe(null)
    expect(parseChallengeList({ entries: [] })).toBe(null)
  })

  it('좋아요 수를 받고, 서버가 아직 안 주면 null 로 둔다', () => {
    expect(parseChallengeList({ challenges: [row], count: 1 })?.challenges[0]).toMatchObject({ likes: 5, outside_likes: 3 })
    const { likes: _l, outside_likes: _o, ...older } = row
    expect(parseChallengeList({ challenges: [older], count: 1 })?.challenges[0]).toMatchObject({ likes: null, outside_likes: null })
    expect(parseChallengeList({ challenges: [{ ...row, likes: -1 }], count: 1 })).toBe(null)
    expect(parseChallengeList({ challenges: [{ ...row, outside_likes: '3' }], count: 1 })).toBe(null)
  })

  it('주최자는 공식·팀 계정·배우 가명으로 나눠 보인다', () => {
    expect(challengeHostLabel({ origin: 'team', host_actor: null, host_is_team: false })).toBe('Acttub 공식(관리자)')
    expect(challengeHostLabel(row)).toBe('팀 계정 · 배우 1234abcd')
    expect(challengeHostLabel({ origin: 'member', host_actor: 'deadbeef', host_is_team: false })).toBe('배우 deadbeef')
    expect(challengeHostLabel({ origin: 'member', host_actor: null, host_is_team: false })).toBe('주최자 탈퇴')
  })

  it('토큰을 붙여 100건을 요청하고, 배포 전(405)이면 그렇다고 알린다', async () => {
    const ok = vi.fn(async () => new Response(JSON.stringify({ challenges: [row], count: 1 }), { status: 200 }))
    const result = await readChallengeList(ok as unknown as typeof fetch, 'secret')
    expect(result.challenges).toHaveLength(1)
    const [url, init] = ok.mock.calls[0] as unknown as [URL, RequestInit]
    expect(String(url)).toContain('https://acttub.com/v2/admin/challenges?limit=100')
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer secret')

    const notYet = vi.fn(async () => new Response('', { status: 405 }))
    await expect(readChallengeList(notYet as unknown as typeof fetch, 'secret')).rejects.toThrow('아직 운영에 배포되지 않았습니다')
    await expect(readChallengeList(ok as unknown as typeof fetch, '')).rejects.toThrow('서버 인증 설정이 없습니다')
  })
})
