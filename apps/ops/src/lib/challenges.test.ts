import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeApi } from '../test/fake-api'
import {
  authorLabel, challengeRefOf, commentsByEntry, groupByChallenge, hostLabel, readChallengeComments, readChallengeList, readChallengeVideos,
  shortLine, videoFilters, type Challenge, type ChallengeComment,
} from './challenges'

const id = (head: string) => `${head}2233-4455-6677-8899-aabbccddeeff`
const entry = {
  id: id('0011'), actor: '1234abcd', created_at: '2026-09-29T01:02:03Z', visibility: 'public', status: 'published', challenge_kind: 'official',
  challenge_ref: 'deadbeef', has_video: true, likes: 3, outside_likes: 2,
}
const comment: ChallengeComment = {
  id: id('0011'), entry_id: id('1111'), entry_actor: '1234abcd', entry_is_team: false, entry_visibility: 'public', challenge_ref: 'deadbeef',
  actor: 'abcd1234', actor_is_team: true, body: '마지막 호흡 좋네요', status: 'visible', created_at: '2026-10-17T05:00:00Z',
}
const challenge: Challenge = {
  id: id('0011'), line: '내가 먼저 말했어야 했는데, 미안해.', work: '액터브 이번 주 대사 #1', character: null, origin: 'member', host_actor: '1234abcd',
  host_is_team: true, duration_days: 7, featured_on: null, starts_at: '2026-10-07T05:00:00Z', ends_at: '2026-10-14T05:00:00Z', state: 'active',
  moderation: 'visible', entries: 3, public_entries: 2, outside_entries: 1, likes: 5, outside_likes: 3,
}
const all = videoFilters(new URLSearchParams())
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

it('공개 여부와 표시 개수는 고를 수 있는 값만 받는다', () => {
  expect(videoFilters(new URLSearchParams('visibility=private&limit=100'))).toEqual({ visibility: 'private', limit: '100' })
  expect(videoFilters(new URLSearchParams('visibility=secret&limit=500'))).toEqual({ visibility: 'all', limit: '50' })
})

it.each([
  ['참여작', () => readChallengeVideos(all), 'entries', entry, '/v2/admin/challenge-videos', { limit: '50', visibility: 'all' }],
  ['댓글', readChallengeComments, 'comments', comment, '/v2/admin/challenge-comments', { limit: '200' }],
  ['챌린지', readChallengeList, 'challenges', challenge, '/v2/admin/challenges', { limit: '100' }],
])('%s: 팀 가명을 붙여 부르고 응답을 그대로 읽는다', async (_name, read, key, row, path, query) => {
  const { call } = fakeApi({ [key]: [row], count: 1 })
  expect(await read()).toEqual({ [key]: [row], count: 1 })
  expect(call().url.pathname).toBe(path)
  expect(Object.fromEntries(call().url.searchParams)).toEqual({ ...query, exclude_actors: 'aaaaaaaa,bbbbbbbb' })
})

it.each([
  [() => readChallengeVideos(all), 'entries', entry, [
    { actor: 'raw-user-id' }, { challenge_ref: 'not-an-alias' }, { status: '<script>' }, { likes: -1 }, { visibility: 'secret' }, { created_at: '어제' },
  ]],
  [readChallengeComments, 'comments', comment, [{ status: 'deleted' }, { actor: 'user@example.com' }, { body: '' }, { body: '👏'.repeat(501) }]],
  [readChallengeList, 'challenges', challenge, [{ state: 'live' }, { host_actor: 'user@example.com' }, { likes: -1 }, { outside_likes: '3' }]],
])('한 줄이라도 틀리면 빈 목록으로 바꾸지 않고 던진다', async (read, key, row, wrong) => {
  for (const reply of [{}, { [key]: [row], count: 0 }, ...wrong.map((change) => ({ [key]: [{ ...row, ...change }], count: 1 }))]) {
    fakeApi(reply)
    await expect(read()).rejects.toThrow('빈 목록으로 처리하지 않았습니다')
  }
})

it('좋아요 수를 서버가 아직 안 주면 null 로 두고, 댓글 길이는 서버처럼 글자 수로 센다', async () => {
  const { likes: _likes, outside_likes: _outside, ...older } = entry
  fakeApi({ entries: [older], count: 1 })
  expect((await readChallengeVideos(all)).entries[0]).toMatchObject({ likes: null, outside_likes: null })
  fakeApi({ entries: [entry, entry], count: 2 })
  await expect(readChallengeVideos(all)).rejects.toThrow('응답 형식')
  fakeApi({ comments: [{ ...comment, body: '👏'.repeat(500) }], count: 1 })
  expect((await readChallengeComments()).comments).toHaveLength(1)
})

describe('화면에 보이는 모양', () => {
  it('댓글을 참여작별로 묶고 오래된 것부터 보인다', () => {
    const later = { ...comment, id: id('2211'), created_at: '2026-10-17T06:00:00Z' }
    const other = { ...comment, id: id('3311'), entry_id: id('4411') }
    const grouped = commentsByEntry([later, other, comment])
    expect(grouped.get(comment.entry_id)?.map((item) => item.id)).toEqual([comment.id, later.id])
    expect(grouped.get(other.entry_id)).toHaveLength(1)
  })

  it('작성자와 주최자는 팀 여부를 붙여 가명으로 보인다', () => {
    expect(authorLabel(comment)).toBe('팀 · 배우 abcd1234')
    expect(authorLabel({ actor: 'abcd1234', actor_is_team: false })).toBe('배우 abcd1234')
    expect(hostLabel({ origin: 'team', host_actor: null, host_is_team: false })).toBe('Acttub 공식(관리자)')
    expect(hostLabel(challenge)).toBe('팀 계정 · 배우 1234abcd')
    expect(hostLabel({ origin: 'member', host_actor: 'deadbeef', host_is_team: false })).toBe('배우 deadbeef')
    expect(hostLabel({ origin: 'member', host_actor: null, host_is_team: false })).toBe('주최자 탈퇴')
  })

  it('참여작을 챌린지 목록 순서로 묶고, 목록에 없는 것은 뒤에 둔다', () => {
    const list = ['aaaaaaaa', 'bbbbbbbb', 'cccccccc'].map((head) => ({ ...challenge, id: `${head}-0000-0000-0000-000000000000` }))
    const rows = ['cccccccc', 'bbbbbbbb', 'dddddddd', 'bbbbbbbb', 'aaaaaaaa'].map((ref, index) => ({ ref, index }))
    const groups = groupByChallenge(rows, (row) => row.ref, list, (row) => row.id.slice(0, 8))
    expect(groups.map((group) => group.key)).toEqual(['aaaaaaaa', 'bbbbbbbb', 'cccccccc', 'dddddddd'])
    expect(groups[1].rows.map((row) => row.index)).toEqual([1, 3])
    expect(groups[3].challenge).toBeNull()
    expect(groupByChallenge(rows, (row) => row.ref, null, (row) => row.id).map((group) => group.key)).toEqual(['cccccccc', 'bbbbbbbb', 'dddddddd', 'aaaaaaaa'])
  })

  it('참여작의 챌린지 표식은 운영 API 와 같은 left(md5(id), 8) 이고, 묶음 머리는 첫 줄 40자다', () => {
    expect(challengeRefOf('abc')).toBe('90015098') // md5('abc') = 900150983cd24fb0d6963f7d28e17f72
    expect(shortLine('짧은 대사\n둘째 줄')).toBe('짧은 대사')
    expect(shortLine('가'.repeat(45))).toBe(`${'가'.repeat(40)}…`)
  })
})
