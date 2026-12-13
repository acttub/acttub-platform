import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  challengeVideoFilters,
  challengeVideoTeamActors,
  normalizeChallengeActor,
  readChallengeVideoPlayback,
  readChallengeVideos,
  validPlaybackUrl,
  type ChallengeVideoEntry,
} from './challenge-videos'

const TEAM_ACTOR_PARAM = 'aaaaaaaa,bbbbbbbb'
beforeEach(() => vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [{ actor: 'aaaaaaaa', who: '테스트' }, { actor: '배우 bbbbbbbb', who: '테스트' }] })))
afterEach(() => vi.unstubAllEnvs())

const entry: ChallengeVideoEntry = {
  id: '00112233-4455-6677-8899-aabbccddeeff',
  actor: '1234abcd',
  created_at: '2026-09-29T01:02:03Z',
  visibility: 'public',
  status: 'published',
  challenge_kind: 'official',
  challenge_ref: 'deadbeef',
  has_video: true,
  likes: 3,
  outside_likes: 2,
}
const listPayload = { entries: [entry], count: 1 }

describe('챌린지 영상 목록', () => {
  afterEach(() => vi.useRealTimers())

  it('참여작 좋아요 수를 받고, 서버가 아직 안 주면 null 로 두며, 틀린 값은 거부한다', async () => {
    const read = (e: unknown) => readChallengeVideos({ visibility: 'all', limit: 50 }, async () => Response.json({ entries: [e], count: 1 }), 'token')
    expect((await read(entry)).entries[0]).toMatchObject({ likes: 3, outside_likes: 2 })
    const { likes: _l, outside_likes: _o, ...older } = entry
    expect((await read(older)).entries[0]).toMatchObject({ likes: null, outside_likes: null })
    await expect(read({ ...entry, likes: -1 })).rejects.toThrow('응답 형식')
  })

  it('공개 여부와 표시 개수를 허용값으로 제한한다', () => {
    expect(challengeVideoFilters(new URLSearchParams('visibility=private&limit=100'))).toEqual({ visibility: 'private', limit: 100 })
    expect(challengeVideoFilters(new URLSearchParams('visibility=secret&limit=500'))).toEqual({ visibility: 'all', limit: 50 })
  })

  it('배우 가명은 8자리와 기존 접두사 형식을 모두 받고 그 외 값은 거부한다', () => {
    expect(normalizeChallengeActor('1234abcd')).toBe('1234abcd')
    expect(normalizeChallengeActor('배우 1234abcd')).toBe('1234abcd')
    expect(normalizeChallengeActor('배우 1234abc')).toBe(null)
    expect(normalizeChallengeActor('user@example.com')).toBe(null)
    expect(challengeVideoTeamActors({ actors: [{ actor: '배우 1234abcd' }, { actor: '1234abcd' }] })).toEqual(['1234abcd'])
    expect(() => challengeVideoTeamActors({ actors: [{ actor: '원본 사용자' }] })).toThrow('올바르지 않은 배우 가명')
  })

  it('팀 가명·필터·서버 인증 헤더를 붙이고 캐시와 리디렉션을 막는다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json(listPayload))
    expect(await readChallengeVideos({ visibility: 'private', limit: 100 }, request, 'server-only-token')).toEqual(listPayload)
    const [input, init] = request.mock.calls[0]
    const url = new URL(String(input))
    expect(url.origin + url.pathname).toBe('https://acttub.com/v2/admin/challenge-videos')
    expect(Object.fromEntries(url.searchParams)).toEqual({ limit: '100', visibility: 'private', exclude_actors: TEAM_ACTOR_PARAM })
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer server-only-token')
    expect(new Headers(init?.headers).get('Accept')).toBe('application/json')
    expect(init?.cache).toBe('no-store')
    expect(init?.redirect).toBe('error')
  })

  it('접두사가 붙은 배우 가명은 정규화하지만 계약 밖 필드는 결과에서 버린다', async () => {
    const payload = { entries: [{ ...entry, actor: '배우 1234abcd', raw_user_id: '절대 노출하지 않음' }], count: 1, debug: '버림' }
    const result = await readChallengeVideos({ visibility: 'all', limit: 50 }, async () => Response.json(payload), 'token')
    expect(result).toEqual(listPayload)
    expect(result.entries[0]).not.toHaveProperty('raw_user_id')
  })

  it('HTTP 오류와 잘못된 payload를 빈 목록으로 바꾸지 않는다', async () => {
    for (const status of [401, 404, 500]) {
      await expect(readChallengeVideos({ visibility: 'all', limit: 50 }, async () => new Response('민감한 본문', { status }), 'token')).rejects.toThrow('챌린지 영상')
    }
    const badPayloads = [
      {},
      { entries: [], count: -1 },
      { entries: [{ ...entry, actor: 'raw-user-id' }], count: 1 },
      { entries: [{ ...entry, challenge_ref: 'not-an-alias' }], count: 1 },
      { entries: [{ ...entry, status: '<script>' }], count: 1 },
      { entries: [{ ...entry }, { ...entry }], count: 2 },
    ]
    for (const payload of badPayloads) {
      await expect(readChallengeVideos({ visibility: 'all', limit: 50 }, async () => Response.json(payload), 'token')).rejects.toThrow('응답 형식')
    }
  })

  it('토큰이 없으면 운영 API를 요청하지 않는다', async () => {
    const request = vi.fn<typeof fetch>()
    await expect(readChallengeVideos({ visibility: 'all', limit: 50 }, request, '')).rejects.toThrow('서버 인증 설정')
    expect(request).not.toHaveBeenCalled()
  })

  it('15초가 지나면 요청을 중단하고 외부 예외 내용을 숨긴다', async () => {
    vi.useFakeTimers()
    const pending = readChallengeVideos({ visibility: 'all', limit: 50 }, async (_input, init) => new Promise((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new Error('Authorization: secret-token')))
    }), 'token')
    const rejection = expect(pending).rejects.toThrow('15초')
    await vi.advanceTimersByTimeAsync(15_000)
    await rejection

    await expect(readChallengeVideos({ visibility: 'all', limit: 50 }, async () => { throw new Error('Authorization: secret-token') }, 'token'))
      .rejects.toThrow('서버에 연결하지 못했습니다')
  })
})

describe('챌린지 영상 재생 주소', () => {
  it('UUID와 팀 제외 가명으로 재생 주소를 요청한다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json({ playback_url: 'https://media.example.test/video.mp4?signature=secret', expires_in: 600 }))
    const result = await readChallengeVideoPlayback(entry.id, request, 'token')
    expect(result.expires_in).toBe(600)
    const [input, init] = request.mock.calls[0]
    const url = new URL(String(input))
    expect(url.pathname).toBe(`/v2/admin/challenge-videos/${entry.id}/playback`)
    expect(url.searchParams.get('exclude_actors')).toBe(TEAM_ACTOR_PARAM)
    expect(init?.cache).toBe('no-store')
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer token')
  })

  it('HTTPS 이외의 scheme·자격 증명·계약 밖 만료 시간을 거부한다', async () => {
    expect(validPlaybackUrl('https://media.example.test/video')).toBe(true)
    expect(validPlaybackUrl('http://media.example.test/video')).toBe(false)
    expect(validPlaybackUrl('javascript:alert(1)')).toBe(false)
    expect(validPlaybackUrl('https://user:pass@media.example.test/video')).toBe(false)
    for (const payload of [
      { playback_url: 'javascript:alert(1)', expires_in: 600 },
      { playback_url: 'https://media.example.test/video', expires_in: 300 },
      { playback_url: 'https://user:pass@media.example.test/video', expires_in: 600 },
      { playback_url: 'https://media.example.test/video' },
    ]) {
      await expect(readChallengeVideoPlayback(entry.id, async () => Response.json(payload), 'token')).rejects.toThrow('응답 형식')
    }
  })

  it('올바르지 않은 UUID는 네트워크 요청 전에 거부한다', async () => {
    const request = vi.fn<typeof fetch>()
    await expect(readChallengeVideoPlayback('../secret', request, 'token')).rejects.toThrow('식별자')
    expect(request).not.toHaveBeenCalled()
  })
})
