import { describe, expect, it } from 'vitest'
import {
  actorKey,
  buildUploadOnlyView,
  formatDuration,
  kstDate,
  recentKstDates,
  uploadOnlyFilters,
  type PracticeRow,
  type UploadOnlyRow,
} from './upload-only'

// 2026-10-12 15:00 KST
const NOW = Date.parse('2026-10-12T06:00:00Z')

const upload = (over: Partial<UploadOnlyRow>): UploadOnlyRow => ({
  upload_intent_id: over.upload_intent_id ?? 'u-' + Math.random().toString(16).slice(2),
  created_at: '2026-10-12T01:00:00.000000Z',
  actor: '배우 aaaaaaaa',
  is_team: false,
  platform: '앱',
  device: 'iOS 앱',
  duration_ms: 12_000,
  ...over,
})
const practice = (over: Partial<PracticeRow>): PracticeRow => ({
  created_at: '2026-10-11T01:00:00.000000Z',
  actor: '배우 aaaaaaaa',
  is_team: false,
  platform: '앱',
  ...over,
})

describe('업로드만 한 영상', () => {
  it('조건을 허용값으로만 읽는다', () => {
    expect(uploadOnlyFilters(new URLSearchParams(''))).toEqual({ days: 14, platform: '', includeTeam: false })
    expect(uploadOnlyFilters(new URLSearchParams('days=30&platform=웹&team=on'))).toEqual({ days: 30, platform: '웹', includeTeam: true })
    expect(uploadOnlyFilters(new URLSearchParams('days=999&platform=x'))).toEqual({ days: 14, platform: '', includeTeam: false })
  })

  it('가명과 한국 날짜를 맞춘다', () => {
    expect(actorKey('배우 1234ABCD')).toBe('1234abcd')
    expect(actorKey('1234abcd')).toBe('1234abcd')
    expect(actorKey('없음')).toBe('')
    // UTC 15:30 은 한국 다음 날 00:30
    expect(kstDate('2026-10-11T15:30:00Z')).toBe('2026-10-12')
    expect(kstDate('2026-10-11T14:59:00Z')).toBe('2026-10-11')
    expect(recentKstDates(NOW, 3)).toEqual(['2026-10-12', '2026-10-11', '2026-10-10'])
  })

  it('길이를 읽기 좋게 쓴다', () => {
    expect(formatDuration(865)).toBe('0.9초')
    expect(formatDuration(191_500)).toBe('3분 12초')
    expect(formatDuration(null)).toBe('—')
  })

  it('팀은 is_team 과 팀 가명 목록 둘 다로 뺀다', () => {
    const view = buildUploadOnlyView({
      uploads: [upload({ actor: '배우 aaaaaaaa' }), upload({ actor: '배우 bbbbbbbb', is_team: true }), upload({ actor: '배우 cccccccc' })],
      practices: [],
      filters: { days: 14, platform: '', includeTeam: false },
      teamActors: ['cccccccc'],
      now: NOW,
    })
    expect(view.rows.map((row) => actorKey(row.actor))).toEqual(['aaaaaaaa'])
    const withTeam = buildUploadOnlyView({
      uploads: [upload({ actor: '배우 aaaaaaaa' }), upload({ actor: '배우 bbbbbbbb', is_team: true })],
      practices: [],
      filters: { days: 14, platform: '', includeTeam: true },
      teamActors: [],
      now: NOW,
    })
    expect(withTeam.rows).toHaveLength(2)
  })

  it('날짜별로 업로드만 한 수와 연습 수를 나란히 센다', () => {
    const view = buildUploadOnlyView({
      uploads: [
        upload({ created_at: '2026-10-12T01:00:00Z', duration_ms: 900 }),
        upload({ created_at: '2026-10-11T16:00:00Z', actor: '배우 dddddddd' }), // 한국 10/12 01:00
        upload({ created_at: '2026-10-11T03:00:00Z' }),
        upload({ created_at: '2026-09-01T03:00:00Z' }), // 기간 밖
      ],
      practices: [practice({ created_at: '2026-10-11T05:00:00Z' }), practice({ created_at: '2026-10-11T06:00:00Z', actor: '배우 eeeeeeee' })],
      filters: { days: 7, platform: '', includeTeam: false },
      teamActors: [],
      now: NOW,
    })
    expect(view.daily).toHaveLength(7)
    expect(view.daily[0]).toEqual({ date: '2026-10-12', uploadOnly: 2, uploadOnlyActors: 2, practices: 0, shortUploads: 1 })
    expect(view.daily[1]).toEqual({ date: '2026-10-11', uploadOnly: 1, uploadOnlyActors: 1, practices: 2, shortUploads: 0 })
    expect(view.totals).toEqual({ uploadOnly: 3, actors: 2, practicedLater: 1, shortUploads: 1, practices: 2 })
  })

  it('같은 배우가 그 뒤에 연습을 시작했는지 표시한다', () => {
    const view = buildUploadOnlyView({
      uploads: [upload({ created_at: '2026-10-11T03:00:00Z' }), upload({ created_at: '2026-10-12T03:00:00Z' })],
      practices: [practice({ created_at: '2026-10-11T04:00:00Z' })],
      filters: { days: 14, platform: '', includeTeam: false },
      teamActors: [],
      now: NOW,
    })
    expect(view.rows.map((row) => [row.created_at, row.practicedLater, row.practiceCount])).toEqual([
      ['2026-10-12T03:00:00Z', false, 1],
      ['2026-10-11T03:00:00Z', true, 1],
    ])
  })

  it('플랫폼 조건은 업로드와 연습에 같이 건다', () => {
    const view = buildUploadOnlyView({
      uploads: [upload({ platform: '앱' }), upload({ platform: '웹', actor: '배우 ffffffff' })],
      practices: [practice({ platform: '웹', created_at: '2026-10-12T02:00:00Z' })],
      filters: { days: 14, platform: '앱', includeTeam: false },
      teamActors: [],
      now: NOW,
    })
    expect(view.rows).toHaveLength(1)
    expect(view.totals.practices).toBe(0)
  })
})
