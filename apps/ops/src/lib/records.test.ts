import { expect, it } from 'vitest'
import { coachEnd, coachTitle, readingEnd, useHref } from './records'
import { row } from '../test/snapshot'

const NOW = Date.parse('2026-12-25T05:20:00Z')
const end = (change: Parameters<typeof row>[0]) => coachEnd(row({ created_at: '2026-12-25T05:00:00Z', ...change }), NOW)

it.each([
  ['막 시작했고 아직 대화가 없으면', { coach_session_id: null }, '영상을 보는 중', 'blue'], ['대화가 열려 있으면', { coach_status: 'open' }, '이야기하는 중', 'blue'],
  ['하루가 지나도록 열려 있으면', { coach_status: 'open', created_at: '2026-12-24T05:00:00Z' }, '중간에 멈춤', undefined], ['대화 전에 하루가 지나면', { coach_session_id: null, created_at: '2026-12-20T05:00:00Z' }, '대화 전에 멈춤', undefined],
  ['분석이 실패하면 대화가 있어도', { status: 'failed' }, '영상 분석 실패', 'amber'], ['코치가 끝내면', { close_reason: 'purpose_closed' }, '코치가 마무리', undefined],
  ['배우가 끝내면', { close_reason: 'user_ended' }, '배우가 끝냄', undefined], ['모르는 까닭이면', { close_reason: 'new_reason' }, '끝남', undefined],
])('코칭: %s', (_name, change, text, tone) => expect([end(change).text, end(change).tone]).toEqual([text, tone]))

it('리딩: 녹음 없이 금방 나간 것은 시작만 한 것이다', () => {
  expect([
    { status: 'completed' }, { status: 'stopped' }, { status: 'in_progress', recording_count: 0, elapsed_seconds: 9 },
    { status: 'in_progress', recording_count: 2, elapsed_seconds: 9 }, { status: 'in_progress' },
  ].map((each) => readingEnd(each).text)).toEqual(['끝까지 읽음', '중간에 그만둠', '시작만 함', '읽는 중', '읽는 중'])
})
it('제목은 배우가 적은 것 가운데 첫 줄이고, 적지 않았으면 없다', () => {
  expect(coachTitle({ situation: ' ', goal: '끝에서 힘이 빠져요\n더', character_context: '은서' })).toBe('끝에서 힘이 빠져요')
  expect(coachTitle({ situation: null, goal: '', character_context: null })).toBeNull()
})
it('연습 하나가 기록 화면 하나로 이어진다', () => {
  const use = { created_at: '', actor: '', signup_at: '', platform: '앱' as const, device: '', status: '', is_team: false as const }
  expect([useHref({ ...use, feature: 'coaching', activity_id: 'coaching:c1' }), useHref({ ...use, feature: 'challenge', activity_id: 'challenge:e1' })]).toEqual(['/ops/sessions/c1', '/ops/challenge-videos/e1'])
})
