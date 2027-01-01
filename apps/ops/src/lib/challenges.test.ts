import { afterEach, describe, expect, it, vi } from 'vitest'
import { POST } from '../pages/ops/challenges.json'
import { fakeApi } from '../test/fake-api'
import { press } from '../test/press'
import {
  challengeRefOf, groupByChallenge, inTab, leftWord, readChallengeComments, readChallengeList, readChallengeVideos, shortLine, weekLine,
  type Challenge, type ChallengeComment,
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
afterEach(() => {
  vi.unstubAllEnvs()
  vi.unstubAllGlobals()
})

it.each([
  ['참여작', readChallengeVideos, 'entries', entry, '/v2/admin/challenge-videos', { limit: '100', visibility: 'all' }],
  ['댓글', readChallengeComments, 'comments', comment, '/v2/admin/challenge-comments', { limit: '200' }],
  ['챌린지', readChallengeList, 'challenges', challenge, '/v2/admin/challenges', { limit: '100' }],
])('%s: 팀 가명을 붙여 부르고 응답을 그대로 읽는다', async (_name, read, key, row, path, query) => {
  const { call } = fakeApi({ [key]: [row], count: 1 })
  expect(await read()).toEqual({ [key]: [row], count: 1 })
  expect(call().url.pathname).toBe(path)
  expect(Object.fromEntries(call().url.searchParams)).toEqual({ ...query, exclude_actors: 'aaaaaaaa,bbbbbbbb' })
})

it.each([
  [readChallengeVideos, 'entries', entry, [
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
  expect((await readChallengeVideos()).entries[0]).toMatchObject({ likes: null, outside_likes: null })
  fakeApi({ entries: [entry, entry], count: 2 })
  await expect(readChallengeVideos()).rejects.toThrow('응답 형식')
  fakeApi({ comments: [{ ...comment, body: '👏'.repeat(500) }], count: 1 })
  expect((await readChallengeComments()).comments).toHaveLength(1)
})

describe('화면에 보이는 모양', () => {
  it('이번 주 대사는 첫날이 오늘까지인 것 가운데 하나뿐이다. 서버가 앱에 보이는 것과 같다', () => {
    const now = Date.parse('2026-12-25T05:20:00Z')
    const row = (featured_on: string | null, state: Challenge['state'] = 'active', moderation = 'visible') => ({ ...challenge, featured_on, state, moderation })
    const words = (...all: Challenge[]) => all.map((each) => weekLine(each, all, now))
    expect(words(row(null), row('2026-12-22'), row('2026-12-15'), row('2026-12-08', 'ended'), row('2026-12-29')))
      .toEqual([null, '이번 주 대사', '지난주 대사', '12월 8일 주의 대사', '12월 29일부터 이번 주 대사'])
    // 새로 정한 것을 숨기면 지난주 것이 도로 나온다.
    expect(words(row('2026-12-22', 'active', 'hidden'), row('2026-12-15'))).toEqual(['12월 22일 주의 대사', '이번 주 대사'])
  })
  it('남은 날을 한국 날짜로 말한다', () => {
    const now = Date.parse('2026-12-25T05:20:00Z')
    const left = (state: Challenge['state']) => leftWord({ state, starts_at: '2026-12-28T15:00:00Z', ends_at: '2026-12-28T15:00:00Z' }, now)
    expect([left('active'), left('scheduled'), left('ended')]).toEqual(['사흘 남음', '12월 29일에 시작', '끝남'])
  })
  it('탭마다 보일 것을 고른다. 신고로 가려진 것도 숨긴 것에 둔다', () => {
    const now = Date.parse('2026-12-25T05:20:00Z')
    const all = [
      { ...challenge, id: 'old', starts_at: '2026-12-20T00:00:00Z', featured_on: '2026-12-15' }, { ...challenge, id: 'next', starts_at: '2026-12-24T00:00:00Z', featured_on: '2026-12-29' },
      { ...challenge, id: 'now', starts_at: '2026-12-22T00:00:00Z', featured_on: '2026-12-22' }, { ...challenge, id: 'ended', state: 'ended' as const }, { ...challenge, id: 'review', moderation: 'review' },
    ]
    const tab = (key: Parameters<typeof inTab>[1]) => inTab(all, key, now).map((row) => row.id)
    expect([tab('now'), tab('week'), tab('ended'), tab('hidden')]).toEqual([['next', 'now', 'old'], ['now', 'next'], ['ended'], ['review']])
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

describe('열고 숨기기', () => {
  const sent = { request_id: id('00aa'), line: ' 그 차,\n탈 수 있었어. ', work: ' 창작 ', character: '', scene_note: '', duration_days: '14', featured_on: '' }
  const body = (call: ReturnType<typeof fakeApi>['call']) => JSON.parse(String(call().init.body))

  it('빈 칸은 보내지 않고, 열면 목록으로 간다', async () => {
    const { call } = fakeApi({ id: id('0011'), line: '그 차, 탈 수 있었어.' })
    expect(await press(POST, sent)).toEqual([200, { done: '챌린지를 열었어요', go: '/ops/challenges' }])
    expect([call().init.method, call().url.pathname, body(call)]).toEqual(['POST', '/v2/admin/challenges', { request_id: id('00aa'), line: '그 차, 탈 수 있었어.', work: '창작', duration_days: 14 }])
  })
  it.each([
    [{ line: ' \n ' }, '대사를 적어 주세요.'], [{ line: '가'.repeat(201) }, '대사는 200자까지 적을 수 있어요.'], [{ work: ' ' }, '작품을 적어 주세요. 지은 대사면 「창작」이라고 적어요.'],
    [{ duration_days: '10' }, '7일이나 14일을 골라 주세요.'], [{ scene_note: '가'.repeat(501) }, '장면 설명은 500자까지 적을 수 있어요.'], [{ featured_on: '2020-01-01' }, '지난 날은 고를 수 없어요.'],
  ])('고쳐야 할 것은 서버로 보내지 않고 알린다: %o', async (change, error) => {
    const { api } = fakeApi({})
    expect(await press(POST, { ...sent, ...change })).toEqual([422, { error }])
    expect(api).not.toHaveBeenCalled()
  })
  it('그사이 다른 사람이 같은 날을 정했으면 그렇다고 알린다', async () => {
    fakeApi({ detail: 'featured_date_conflict' }, { status: 422 })
    expect(await press(POST, sent)).toEqual([422, { error: '그날에는 이미 다른 대사가 있어요. 다른 날을 골라 주세요.' }])
  })
  it('숨긴 것을 되돌리면 숨기기 전의 모습으로 돌아간다', async () => {
    const { call } = fakeApi({ id: id('0011') })
    const [status, answer] = await press(POST, { id: id('0011'), moderation: 'hidden', was: 'review', entries: '12' })
    expect([status, answer.done, body(call)]).toEqual([200, '챌린지와 참여작 12편을 숨겼어요', { moderation: 'hidden' }])
    const undone = fakeApi({ id: id('0011') })
    expect((await press(POST, answer.undo))[0]).toBe(200)
    expect(body(undone.call)).toEqual({ moderation: 'review' })
    expect((await press(POST, { id: id('0011'), moderation: 'hidden', was: 'visible', entries: 0 }))[1].done).toBe('챌린지를 숨겼어요')
  })
})
