import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  isReadingId,
  readingFilters,
  READING_FILTER_STATUSES,
  readingErrorMessage,
  readReadingSessions,
  readReadingDetail,
  readReadingPlayback,
  type ReadingSession,
  type ReadingLine,
  type ReadingRecording,
} from './reading-records'

const TEAM_ACTOR_PARAM = 'aaaaaaaa,bbbbbbbb'
beforeEach(() => vi.stubEnv('OPS_TEAM_ACTORS', JSON.stringify({ actors: [{ actor: 'aaaaaaaa', who: '테스트' }, { actor: '배우 bbbbbbbb', who: '테스트' }] })))
afterEach(() => vi.unstubAllEnvs())

const session: ReadingSession = {
  id: '00112233-4455-6677-8899-aabbccddeeff',
  actor: '1234abcd',
  script_title: '갈매기 3막',
  started_at: '2026-09-29T01:02:03Z',
  ended_at: null,
  status: 'in_progress',
  mode: 'read',
  elapsed_seconds: 120,
  recording_count: 2,
}
const listPayload = { sessions: [session], count: 1 }

const line: ReadingLine = {
  id: '11223344-5566-7788-99aa-bbccddeeff00',
  ordinal: 1,
  kind: 'dialogue',
  character_name: '니나',
  text: '나는 갈매기예요.',
  in_range: true,
  is_mine: true,
}
const recording: ReadingRecording = {
  id: '22334455-6677-8899-aabb-ccddeeff0011',
  line_id: line.id,
  attempt_no: 1,
  duration_ms: 4200,
  created_at: '2026-09-29T01:05:00Z',
  transcript_source: 'stt',
  transcript: '나는 갈매기예요',
  matched: true,
}
const detailPayload = { session, lines: [line], recordings: [recording] }

describe('리딩 회차 목록', () => {
  afterEach(() => vi.useRealTimers())

  it('상태와 표시 개수를 허용값으로 제한한다', () => {
    expect(readingFilters(new URLSearchParams('status=completed&limit=100'))).toEqual({ status: 'completed', limit: 100 })
    expect(readingFilters(new URLSearchParams('status=deleted&limit=999'))).toEqual({ status: 'all', limit: 50 })
    expect(readingFilters(new URLSearchParams())).toEqual({ status: 'all', limit: 50 })
  })

  it('중단(stopped)은 서버에서 없어져 필터로 고를 수 없고, 옛 회차의 stopped 는 그대로 읽는다', () => {
    expect(READING_FILTER_STATUSES).toEqual(['in_progress', 'completed'])
    expect(readingFilters(new URLSearchParams('status=stopped'))).toEqual({ status: 'all', limit: 50 })
  })

  it('UUID 형식만 리딩 회차/녹음 식별자로 인정한다', () => {
    expect(isReadingId(session.id)).toBe(true)
    expect(isReadingId(session.id.toUpperCase())).toBe(true)
    expect(isReadingId('../secret')).toBe(false)
    expect(isReadingId('00112233')).toBe(false)
    expect(isReadingId(undefined)).toBe(false)
  })

  it('팀 가명 제외·서버 인증 헤더를 붙이고 캐시와 리디렉션을 막는다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json(listPayload))
    const result = await readReadingSessions({ status: 'completed', limit: 100 }, request, 'server-only-token')
    expect(result).toEqual(listPayload)
    const [input, init] = request.mock.calls[0]
    const url = new URL(String(input))
    expect(url.origin + url.pathname).toBe('https://acttub.com/v2/admin/reading-sessions')
    expect(Object.fromEntries(url.searchParams)).toEqual({ status: 'completed', limit: '100', exclude_actors: TEAM_ACTOR_PARAM })
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer server-only-token')
    expect(new Headers(init?.headers).get('Accept')).toBe('application/json')
    expect(init?.cache).toBe('no-store')
    expect(init?.redirect).toBe('error')
  })

  it('접두사가 붙은 배우 가명은 정규화하지만 계약 밖 필드는 결과에서 버린다', async () => {
    const payload = { sessions: [{ ...session, actor: '배우 1234abcd', raw_user_id: '절대 노출하지 않음' }], count: 1, debug: '버림' }
    const result = await readReadingSessions({ status: 'all', limit: 50 }, async () => Response.json(payload), 'token')
    expect(result).toEqual(listPayload)
    expect(result.sessions[0]).not.toHaveProperty('raw_user_id')
  })

  it('HTTP 오류의 민감한 본문을 그대로 내보내지 않는다', async () => {
    await expect(readReadingSessions({ status: 'all', limit: 50 }, async () => new Response('민감한 본문', { status: 404 }), 'token'))
      .rejects.toThrow('제외되었습니다')
    for (const status of [401, 500]) {
      const error = await readReadingSessions({ status: 'all', limit: 50 }, async () => new Response('민감한 본문', { status }), 'token').catch(e => e)
      expect(error).toBeInstanceOf(Error)
      expect(String(error.message)).not.toContain('민감한 본문')
    }
  })

  it('잘못된 목록 payload를 빈 목록으로 바꾸지 않는다', async () => {
    const badPayloads = [
      {},
      { sessions: [], count: -1 },
      { sessions: [{ ...session, actor: 'raw-user-id' }], count: 1 },
      { sessions: [{ ...session, status: '<script>' }], count: 1 },
      { sessions: [{ ...session }, { ...session }], count: 2 },
      { sessions: [session], count: 2 },
    ]
    for (const payload of badPayloads) {
      await expect(readReadingSessions({ status: 'all', limit: 50 }, async () => Response.json(payload), 'token')).rejects.toThrow('응답 형식')
    }
  })

  it('서버 인증 토큰이 없으면 운영 API를 요청하지 않는다', async () => {
    const request = vi.fn<typeof fetch>()
    await expect(readReadingSessions({ status: 'all', limit: 50 }, request, '')).rejects.toThrow('서버 인증 설정')
    expect(request).not.toHaveBeenCalled()
  })

  it('15초가 지나면 요청을 중단하고 외부 예외 내용은 숨긴다', async () => {
    vi.useFakeTimers()
    const pending = readReadingSessions({ status: 'all', limit: 50 }, async (_input, init) => new Promise((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new Error('Authorization: secret-token')))
    }), 'token')
    const rejection = expect(pending).rejects.toThrow('제한 시간')
    await vi.advanceTimersByTimeAsync(15_000)
    await rejection
    vi.useRealTimers()

    await expect(readReadingSessions({ status: 'all', limit: 50 }, async () => { throw new Error('Authorization: secret-token') }, 'token'))
      .rejects.toThrow('서버에 연결하지 못했습니다')
  })
})

describe('리딩 회차 상세', () => {
  it('올바르지 않은 회차 식별자는 네트워크 요청 전에 거부한다', async () => {
    const request = vi.fn<typeof fetch>()
    await expect(readReadingDetail('../secret', request, 'token')).rejects.toThrow('올바르지 않은 리딩 회차')
    expect(request).not.toHaveBeenCalled()
  })

  it('회차·대사·녹음을 조회해 직렬화한다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json(detailPayload))
    const result = await readReadingDetail(session.id, request, 'token')
    expect(result).toEqual(detailPayload)
    const [input, init] = request.mock.calls[0]
    expect(new URL(String(input)).pathname).toBe(`/v2/admin/reading-sessions/${session.id}`)
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer token')
  })

  it('대문자 UUID로 요청해도 응답 id 비교는 대소문자를 가리지 않는다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json(detailPayload))
    const result = await readReadingDetail(session.id.toUpperCase(), request, 'token')
    expect(result.session.id).toBe(session.id)
  })

  it('상세 응답의 회차 id가 요청한 id와 다르면 거부한다', async () => {
    const mismatched = { ...detailPayload, session: { ...session, id: '99998888-7777-6666-5555-444433332222' } }
    await expect(readReadingDetail(session.id, async () => Response.json(mismatched), 'token')).rejects.toThrow('응답 형식')
  })

  it('녹음의 line_id가 대본에 없는 줄을 가리키면 거부한다(외래키 검사)', async () => {
    const orphan = { ...detailPayload, recordings: [{ ...recording, line_id: '00000000-0000-0000-0000-000000000000' }] }
    await expect(readReadingDetail(session.id, async () => Response.json(orphan), 'token')).rejects.toThrow('응답 형식')
  })

  it('대사나 녹음 id가 중복되면 거부한다', async () => {
    const dupLines = { ...detailPayload, lines: [line, line] }
    await expect(readReadingDetail(session.id, async () => Response.json(dupLines), 'token')).rejects.toThrow('응답 형식')
    const dupRecordings = { ...detailPayload, recordings: [recording, recording] }
    await expect(readReadingDetail(session.id, async () => Response.json(dupRecordings), 'token')).rejects.toThrow('응답 형식')
  })

  it('대사나 녹음 하나라도 형식이 어긋나면 상세 전체를 거부한다', async () => {
    const badLine = { ...detailPayload, lines: [{ ...line, kind: 'chorus' }] }
    await expect(readReadingDetail(session.id, async () => Response.json(badLine), 'token')).rejects.toThrow('응답 형식')
    const badRecording = { ...detailPayload, recordings: [{ ...recording, attempt_no: 0 }] }
    await expect(readReadingDetail(session.id, async () => Response.json(badRecording), 'token')).rejects.toThrow('응답 형식')
  })

  it('전사 원문 등 계약 밖 필드는 결과에서 버린다', async () => {
    const payload = { ...detailPayload, recordings: [{ ...recording, raw_audio_url: '절대 노출 금지' }], leak: '버림' }
    const result = await readReadingDetail(session.id, async () => Response.json(payload), 'token')
    expect(result).toEqual(detailPayload)
    expect(result.recordings[0]).not.toHaveProperty('raw_audio_url')
  })
})

describe('리딩 녹음 재생 주소', () => {
  const recordingId = recording.id

  it('UUID와 팀 제외 가명으로 재생 주소를 요청한다', async () => {
    const request = vi.fn<typeof fetch>(async () => Response.json({ playback_url: 'https://media.example.test/a.mp3?sig=secret', expires_in: 600 }))
    const result = await readReadingPlayback(recordingId, request, 'token')
    expect(result.expires_in).toBe(600)
    const [input, init] = request.mock.calls[0]
    const url = new URL(String(input))
    expect(url.pathname).toBe(`/v2/admin/reading-recordings/${recordingId}/playback`)
    expect(url.searchParams.get('exclude_actors')).toBe(TEAM_ACTOR_PARAM)
    expect(init?.cache).toBe('no-store')
    expect(init?.redirect).toBe('error')
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer token')
  })

  it('HTTPS 이외 scheme·자격 증명 포함·TTL이 600이 아닌 응답(악성 URL 포함)을 모두 거부한다', async () => {
    for (const payload of [
      { playback_url: 'javascript:alert(1)', expires_in: 600 },
      { playback_url: 'http://media.example.test/a.mp3', expires_in: 600 },
      { playback_url: 'https://user:pass@media.example.test/a.mp3', expires_in: 600 },
      { playback_url: 'https://media.example.test/a.mp3', expires_in: 300 },
      { playback_url: 'https://media.example.test/a.mp3', expires_in: 601 },
      { playback_url: 'https://media.example.test/a.mp3' },
      { playback_url: 'a'.repeat(9000), expires_in: 600 },
    ]) {
      await expect(readReadingPlayback(recordingId, async () => Response.json(payload), 'token')).rejects.toThrow('응답 형식')
    }
  })

  it('올바르지 않은 녹음 식별자는 네트워크 요청 전에 거부한다', async () => {
    const request = vi.fn<typeof fetch>()
    await expect(readReadingPlayback('../secret', request, 'token')).rejects.toThrow('식별자')
    expect(request).not.toHaveBeenCalled()
  })
})

describe('리딩 오류 메시지', () => {
  it('알 수 없는 예외는 공통 문구로 감싸 민감한 내용을 노출하지 않는다', () => {
    expect(readingErrorMessage(new Error('Authorization: secret-token'))).toBe('리딩 요청을 처리하지 못했습니다.')
    expect(readingErrorMessage('문자열 예외')).toBe('리딩 요청을 처리하지 못했습니다.')
  })
})
