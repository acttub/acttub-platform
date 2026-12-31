import { afterEach, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import { readingFilters, readReadingDetail, readReadingSessions } from './reading-records'

const session = {
  id: '00112233-4455-6677-8899-aabbccddeeff', actor: '1234abcd', script_title: '갈매기 3막', started_at: '2026-09-29T01:02:03Z', ended_at: null,
  status: 'in_progress', mode: 'read', elapsed_seconds: 120, recording_count: 2,
}
const line = {
  id: '11223344-5566-7788-99aa-bbccddeeff00', ordinal: 1, kind: 'dialogue', character_name: '니나', text: '나는 갈매기예요.', in_range: true, is_mine: true,
}
const recording = {
  id: '22334455-6677-8899-aabb-ccddeeff0011', line_id: line.id, attempt_no: 1, duration_ms: 4200, created_at: '2026-09-29T01:05:00Z',
  transcript_source: 'stt', transcript: '나는 갈매기예요', matched: true,
}
const detail = { session, lines: [line], recordings: [recording] }
const all = readingFilters(new URLSearchParams())
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

it('상태와 표시 개수는 고를 수 있는 값만 받는다. 서버에서 없어진 중단(stopped)은 고를 수 없다', () => {
  expect(readingFilters(new URLSearchParams('status=completed&limit=100'))).toEqual({ status: 'completed', limit: '100' })
  for (const query of ['', 'status=deleted&limit=999', 'status=stopped']) expect(readingFilters(new URLSearchParams(query))).toEqual({ status: 'all', limit: '50' })
})

it('목록을 팀 가명을 빼 달라고 부르고, 옛 회차의 stopped 도 읽는다', async () => {
  const sessions = [{ ...session, status: 'stopped' }]
  const { call } = fakeApi({ sessions, count: 1 })
  expect(await readReadingSessions({ status: 'completed', limit: '100' })).toEqual({ sessions, count: 1 })
  expect(String(call().url)).toBe('https://acttub.com/v2/admin/reading-sessions?status=completed&limit=100&exclude_actors=aaaaaaaa%2Cbbbbbbbb')
})

it('목록의 모양이 다르면 빈 목록으로 바꾸지 않는다', async () => {
  const wrong = [{ actor: 'raw-user-id' }, { status: '<script>' }].map((change) => ({ sessions: [{ ...session, ...change }], count: 1 }))
  for (const reply of [{}, { sessions: [], count: -1 }, { sessions: [session, session], count: 2 }, { sessions: [session], count: 2 }, ...wrong]) {
    fakeApi(reply)
    await expect(readReadingSessions(all)).rejects.toThrow('리딩 목록 응답 형식')
  }
})

it('글자는 서버처럼 이모지 하나를 하나로 세고, 읽지 못한 회차는 그 줄만 뺀다', async () => {
  const longest = { ...session, script_title: '🎭'.repeat(200) }
  const tooLong = { ...session, id: line.id, script_title: '🎭'.repeat(201) }
  fakeApi({ sessions: [longest, tooLong, { ...session, id: recording.id, status: 'paused' }, null], count: 4 })
  expect(await readReadingSessions(all)).toEqual({ sessions: [longest], count: 4 })
})

it('줄 수도 서버가 저장하는 10,000줄까지 읽는다', async () => {
  const lines = Array.from({ length: 10_001 }, (_, i) => ({ ...line, id: `11223344-5566-7788-99aa-${String(i).padStart(12, '0')}`, ordinal: i + 1 }))
  fakeApi({ session, lines: lines.slice(1), recordings: [] })
  expect((await readReadingDetail(session.id)).lines).toHaveLength(10_000)
  fakeApi({ session, lines, recordings: [] })
  await expect(readReadingDetail(session.id)).rejects.toThrow('리딩 상세 응답 형식')
})

it('회차를 고르면 대본과 녹음을 읽는다. 대문자로 적은 주소도 같은 회차다', async () => {
  const { call } = fakeApi(detail)
  expect(await readReadingDetail(session.id.toUpperCase())).toEqual(detail)
  expect(call().url.pathname.toLowerCase()).toBe(`/v2/admin/reading-sessions/${session.id}`)
})

it('다른 회차, 대본에 없는 줄의 녹음, 겹친 id, 틀린 값이 하나라도 있으면 상세 전체를 거부한다', async () => {
  const other = '99998888-7777-6666-5555-444433332222'
  for (const change of [
    { session: { ...session, id: other } }, { recordings: [{ ...recording, line_id: other }] }, { lines: [line, line] }, { recordings: [recording, recording] },
    { lines: [{ ...line, kind: 'chorus' }] }, { recordings: [{ ...recording, attempt_no: 0 }] },
  ]) {
    fakeApi({ ...detail, ...change })
    await expect(readReadingDetail(session.id)).rejects.toThrow('리딩 상세 응답 형식')
  }
})

it('없는 회차는 까닭을 말하고, 식별자가 아니면 부르지 않는다', async () => {
  const { api } = fakeApi({}, { status: 404 })
  await expect(readReadingDetail('../secret')).rejects.toThrow('올바르지 않은 리딩 회차')
  expect(api).not.toHaveBeenCalled()
  await expect(readReadingDetail(session.id)).rejects.toThrow('조회 대상에서 제외되었습니다')
})
