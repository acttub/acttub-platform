import { afterEach, describe, it, expect, vi } from 'vitest'
import { feedbackFilters, filterFeedback, readFeedback, type FeedbackItem } from './feedback'
const item: FeedbackItem = { id: 'id-1', kind: 'exit_survey', created_at: '2026-09-26T08:00:00Z', actor: '배우 1234abcd', is_team: false, body: '<script>alert(1)</script>\n좋아요', rating: null, status: 'answered', source: 'coach', trigger: 'back', practice_id: 'practice-1', reading_session_id: null, reading_mode: null, reading_record: null }
const reading: FeedbackItem = { ...item, id: 'id-2', kind: 'reading_rating', body: '상대역 목소리가 어색해요', rating: 'bad', status: null, source: 'reading', trigger: null, practice_id: null, reading_session_id: '00112233-4455-6677-8899-aabbccddeeff', reading_mode: 'quiz', reading_record: true }
const ok = (body: unknown) => vi.fn().mockResolvedValue(new Response(JSON.stringify(body)))
const payload = { items: [item], limit: 100, has_more: false }
describe('feedback', () => {
  afterEach(() => vi.unstubAllEnvs())
  it('기본은 팀·건너뜀 제외와 종류 전체', () => {
    const filters = feedbackFilters(new URLSearchParams('feedback_kind=oops&feedback_team=true'))
    expect(filters).toEqual({ includeTeam: false, kind: 'all', showDismissed: false })
    expect(filterFeedback([item, { ...item, is_team: true }, { ...item, status: 'dismissed' }], filters)).toEqual([item])
  })
  it('종류와 팀·건너뜀 필터를 따로 적용한다', () => {
    const rating = { ...item, kind: 'note_rating' as const, is_team: true, rating: 'helpful' }
    expect(filterFeedback([item, rating], feedbackFilters(new URLSearchParams('feedback_kind=note_rating&feedback_team=1&feedback_dismissed=1')))).toEqual([rating])
  })
  it('본문 원문은 보존하고 인증·팀 제외·캐시 금지를 요청한다', async () => {
    vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [{ actor: 'aaaaaaaa', who: '테스트' }, { actor: 'bbbbbbbb', who: '테스트' }] }))
    const request = vi.fn().mockResolvedValue(new Response(JSON.stringify(payload)))
    expect(await readFeedback(false, request, 'test-only')).toEqual(payload)
    const [url, init] = request.mock.calls[0]
    const query = new URL(url).searchParams
    expect(query.get('include_team')).toBe('false')
    expect(query.get('exclude_actors')).toBe('aaaaaaaa,bbbbbbbb')
    expect(query.get('limit')).toBe('100')
    expect(init.headers.Authorization).toBe('Bearer test-only')
    expect(init.cache).toBe('no-store')
  })
  it('익명화된 설문 본문도 표시한다', async () => {
    const anonymous = { ...item, actor: '익명', practice_id: null }
    const request = vi.fn().mockResolvedValue(new Response(JSON.stringify({ ...payload, items: [anonymous] })))
    expect((await readFeedback(false, request, 'test-only')).items).toEqual([anonymous])
  })
  it('팀 포함은 명시적으로 요청한다', async () => {
    const request = vi.fn().mockResolvedValue(new Response(JSON.stringify(payload)))
    await readFeedback(true, request, 'test-only')
    expect(new URL(request.mock.calls[0][0]).searchParams.get('include_team')).toBe('true')
  })
  it('미배포·권한 오류는 0건으로 바꾸지 않는다', async () => {
    for (const code of [404, 401, 500]) {
      await expect(readFeedback(false, vi.fn().mockResolvedValue(new Response('', { status: code })), 'test-only')).rejects.toThrow(/리뷰/)
    }
  })
  it('잘못된 응답과 누락 필드는 오류로 처리한다', async () => {
    for (const bad of [{}, { ...payload, items: [{ ...item, actor: 'raw-uuid' }] }, { ...payload, items: [{ ...item, body: undefined }] }]) {
      await expect(readFeedback(false, vi.fn().mockResolvedValue(new Response(JSON.stringify(bad))), 'test-only')).rejects.toThrow('응답 형식')
    }
  })
  it('인증 설정이 없으면 요청하지 않는다', async () => {
    const request = vi.fn()
    await expect(readFeedback(false, request, '')).rejects.toThrow('인증 설정')
    expect(request).not.toHaveBeenCalled()
  })
  it('네트워크 예외의 민감한 내용은 노출하지 않는다', async () => {
    const request = vi.fn().mockRejectedValue(new Error('Authorization: secret-value'))
    await expect(readFeedback(false, request, 'test-only')).rejects.toThrow('리뷰 서버에 연결하지 못했습니다')
  })
  it('리딩 평가 종류와 대본·방식·녹음 여부를 받는다', async () => {
    const quiet = { ...reading, id: 'id-3', body: null, rating: 'good', reading_mode: 'read', reading_record: false }
    expect((await readFeedback(false, ok({ ...payload, items: [item, reading, quiet] }), 'test-only')).items).toEqual([item, reading, quiet])
  })
  it('새 필드가 없는 옛 응답도 받고 null 로 채운다', async () => {
    const { reading_session_id, reading_mode, reading_record, ...old } = item
    const result = await readFeedback(false, ok({ ...payload, items: [old] }), 'test-only')
    expect(result.items).toEqual([item])
  })
  it('리딩 평가 필드가 계약과 다르면 오류로 처리한다', async () => {
    for (const bad of [
      { ...reading, rating: 'helpful' },
      { ...reading, source: 'coach' },
      { ...reading, reading_session_id: 'not-a-uuid' },
      { ...reading, reading_mode: 'sing' },
      { ...reading, reading_record: 'yes' },
      { ...reading, kind: 'other' },
      { ...item, reading_session_id: 123 },
    ]) {
      await expect(readFeedback(false, ok({ ...payload, items: [bad] }), 'test-only')).rejects.toThrow('응답 형식')
    }
  })
  it('종류 필터로 리딩 평가만 고른다', () => {
    const filters = feedbackFilters(new URLSearchParams('feedback_kind=reading_rating'))
    expect(filters.kind).toBe('reading_rating')
    expect(filterFeedback([item, reading], filters)).toEqual([reading])
  })
})
