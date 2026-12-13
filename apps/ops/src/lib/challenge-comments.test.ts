import { describe, expect, it, vi } from 'vitest'
import {
  commentAuthorLabel, commentsByEntry, parseChallengeComments, readChallengeComments, type ChallengeCommentRow,
} from './challenge-comments'

const row: ChallengeCommentRow = {
  id: '00112233-4455-6677-8899-aabbccddeeff',
  entry_id: '11112233-4455-6677-8899-aabbccddeeff',
  entry_actor: '1234abcd',
  entry_is_team: false,
  entry_visibility: 'public',
  challenge_ref: 'deadbeef',
  actor: 'abcd1234',
  actor_is_team: true,
  body: '마지막 호흡 좋네요',
  status: 'visible',
  created_at: '2026-10-17T05:00:00Z',
}

describe('챌린지 댓글', () => {
  it('올바른 응답만 받고, 한 줄이라도 틀리면 빈 목록으로 바꾸지 않는다', () => {
    expect(parseChallengeComments({ comments: [row], count: 1 })).toEqual({ comments: [row], count: 1 })
    expect(parseChallengeComments({ comments: [{ ...row, status: 'deleted' }], count: 1 })).toBe(null)
    expect(parseChallengeComments({ comments: [{ ...row, actor: 'user@example.com' }], count: 1 })).toBe(null)
    expect(parseChallengeComments({ comments: [{ ...row, body: '' }], count: 1 })).toBe(null)
    expect(parseChallengeComments({ comments: [row], count: 0 })).toBe(null)
    expect(parseChallengeComments({ entries: [] })).toBe(null)
  })

  it('참여작별로 묶고 오래된 댓글부터 보인다', () => {
    const later = { ...row, id: '22112233-4455-6677-8899-aabbccddeeff', created_at: '2026-10-17T06:00:00Z' }
    const other = { ...row, id: '33112233-4455-6677-8899-aabbccddeeff', entry_id: '44112233-4455-6677-8899-aabbccddeeff' }
    const grouped = commentsByEntry([later, other, row])
    expect(grouped.get(row.entry_id)?.map((item) => item.id)).toEqual([row.id, later.id])
    expect(grouped.get(other.entry_id)).toHaveLength(1)
  })

  it('작성자는 팀 여부를 붙여 가명으로 보인다', () => {
    expect(commentAuthorLabel(row)).toBe('팀 · 배우 abcd1234')
    expect(commentAuthorLabel({ actor: 'abcd1234', actor_is_team: false })).toBe('배우 abcd1234')
  })

  it('토큰을 붙여 200건을 요청하고, 배포 전(404)이면 그렇다고 알린다', async () => {
    const ok = vi.fn(async () => new Response(JSON.stringify({ comments: [row], count: 1 }), { status: 200 }))
    const result = await readChallengeComments(ok as unknown as typeof fetch, 'secret')
    expect(result.comments).toHaveLength(1)
    const [url, init] = ok.mock.calls[0] as unknown as [URL, RequestInit]
    expect(String(url)).toContain('https://acttub.com/v2/admin/challenge-comments?limit=200')
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer secret')

    const notYet = vi.fn(async () => new Response('', { status: 404 }))
    await expect(readChallengeComments(notYet as unknown as typeof fetch, 'secret')).rejects.toThrow('아직 운영에 배포되지 않았습니다')
    await expect(readChallengeComments(ok as unknown as typeof fetch, '')).rejects.toThrow('서버 인증 설정이 없습니다')
  })
})
