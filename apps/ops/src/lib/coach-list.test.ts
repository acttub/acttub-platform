import { describe, expect, it } from 'vitest'
import { row } from '../test/snapshot'
import { activeFilters, coachFilters, filterCoaching, recordCounts } from './coach-list'

const NOW = Date.parse('2026-12-25T05:20:00Z')
const ago = (days: number) => new Date(NOW - days * 86_400_000).toISOString()
const rows = [
  row({ practice_session_id: 'open', created_at: ago(0.1), coach_status: 'open', turns_actor: 4 }),
  row({ practice_session_id: 'left', created_at: ago(3), coach_status: 'open', turns_actor: 1, device: 'iOS 앱' }),
  row({ practice_session_id: 'done', created_at: ago(10), close_reason: 'exhausted', turns_actor: 3, platform: '웹', device: '맥' }),
  row({ practice_session_id: 'fail', created_at: ago(40), status: 'failed', coach_session_id: null, turns_actor: 0, actor: '배우 자문' }),
  row({ practice_session_id: 'team', created_at: ago(1), close_reason: 'user_ended', is_team: true }),
  row({ practice_session_id: 'never', created_at: ago(50), coach_session_id: null, turns_actor: 0, device: '안드로이드 앱' }),
]
const pick = (query: string) => filterCoaching(rows, coachFilters(new URLSearchParams(query)), (actor) => actor === '배우 자문', NOW).map((each) => each.practice_session_id)

describe('코칭 기록 거르기', () => {
  it.each([
    ['', ['open', 'left', 'done', 'fail', 'never']], ['who=team', ['open', 'left', 'done', 'fail', 'team', 'never']], ['who=advisor', ['fail']],
    ['end=talking', ['open']], ['end=stopped', ['left']], ['end=stopped&end=failed', ['left', 'fail']], ['end=unstarted', ['never']],
    ['days=d7', ['open', 'left']], ['days=d28', ['open', 'left', 'done']],
    ['place=iPhone', ['left']], ['place=웹', ['done']],
    ['turns=none', ['fail', 'never']], ['turns=few', ['left']], ['turns=many', ['open', 'done']],
    ['days=d7&end=coach', []],
  ])('%s', (query, expected) => expect(pick(query)).toEqual(expected))

  it('모르는 조건은 없는 것으로 본다', () => {
    expect(activeFilters(coachFilters(new URLSearchParams('end=x&days=3&place=toString&who=constructor')))).toEqual([])
  })
  it('켠 조건을 하나씩 끌 수 있게 이름과 값을 준다', () => {
    expect(activeFilters(coachFilters(new URLSearchParams('end=failed&end=stopped&days=d7&turns=few'))).map(({ name, value, text }) => `${name}=${value} ${text}`))
      .toEqual(['days=d7 지난 7일', 'turns=few 1–2번 주고받음', 'end=failed 영상 분석 실패', 'end=stopped 중간에 멈춤'])
  })
})

it('못 받은 수는 0이 아니라 모르는 것이다', () => {
  expect(recordCounts({ core: null, uses: null })).toEqual({ sessions: null, 'reading-sessions': null, 'challenge-videos': null, uploads: null })
  expect(recordCounts({ core: { upload_only_rows: [{ is_team: true }, { is_team: false }] }, uses: [] })).toMatchObject({ sessions: 0, uploads: 1 })
})
