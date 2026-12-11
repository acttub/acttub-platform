import { describe, expect, it } from 'vitest'
import { deriveApp, analysisRate, timezoneLabel } from './app-analytics'

const sample = {
  ok: true,
  error: null,
  data: {
    property_id: '545791576',
    timezone: 'Etc/GMT-9',
    fetched_at: '2026-08-18T15:47:18+09:00',
    realtime: { active_users: 1 },
    active: {
      today: 2, d7: 32, d28: 73,
      days: [
        { date: '2026-08-12', users: 17 }, { date: '2026-08-13', users: 18 },
        { date: '2026-08-14', users: 21 }, { date: '2026-08-15', users: 0 },
        { date: '2026-08-16', users: 5 }, { date: '2026-08-17', users: 2 },
        { date: '2026-08-18', users: 2 },
      ],
    },
    installs: { first_open_7d: 11, app_remove_7d: 15, first_open_28d: 70, app_remove_28d: 29 },
    platforms: [
      { platform: 'Android', active_7d: 22, new_7d: 2, sessions_7d: 58 },
      { platform: 'iOS', active_7d: 10, new_7d: 9, sessions_7d: 14 },
    ],
    versions: [{ version: '0.0.3', users_7d: 23 }, { version: '0.0.4', users_7d: 7 }],
    events: [
      { event: 'screen_view', today: 57, d7: 972 },
      { event: 'analysis_complete', today: 3, d7: 15 },
    ],
    analysis: {
      today: { start: 3, complete: 3, failed: 0 },
      d7: { start: 15, complete: 12, failed: 2 },
      days: [{ date: '2026-08-18', start: 3, complete: 3, failed: 0 }],
    },
    screens: [
      { screen: '(not set)', views_7d: 465, users_7d: 30 },
      { screen: '/(tabs)', views_7d: 119, users_7d: 30 },
    ],
  },
}

describe('deriveApp', () => {
  it('정상 스냅샷을 화면 모델로 바꾼다', () => {
    const app = deriveApp(sample)
    expect(app.ok).toBe(true)
    expect(app.active.d7).toBe(32)
    expect(app.days.map((d) => d.users)).toEqual([17, 18, 21, 0, 5, 2, 2])
    expect(app.platforms[0]).toMatchObject({ platform: 'Android', active_7d: 22 })
    expect(app.realtimeUsers).toBe(1)
    expect(app.installs.first_open_7d).toBe(11)
  })

  it('분석 성공률·실패율은 시작 대비 비율이다 (시작 0 이면 null)', () => {
    const app = deriveApp(sample)
    expect(app.analysis.d7).toMatchObject({ start: 15, complete: 12, failed: 2, completeRate: 80, failedRate: 13 })
    expect(analysisRate({ start: 0, complete: 0, failed: 0 })).toMatchObject({ completeRate: null, failedRate: null })
  })

  it('화면 이름 (not set) 은 "이름 없음"으로 보여 준다', () => {
    const app = deriveApp(sample)
    expect(app.screens[0].label).toBe('이름 없음')
    expect(app.screens[1].label).toBe('/(tabs)')
  })

  it('구역이 없거나 실패면 ok=false 에 사유를 남기고 빈 배열로 그린다 — 화면이 터지지 않는다', () => {
    const missing = deriveApp(undefined)
    expect(missing.ok).toBe(false)
    expect(missing.error).toContain('수집기')
    expect(missing.platforms).toEqual([])
    expect(missing.days).toEqual([])
    const failed = deriveApp({ ok: false, error: 'GA4 403', data: null })
    expect(failed.ok).toBe(false)
    expect(failed.error).toBe('GA4 403')
  })

  it('필드가 일부 빠진 구버전 스냅샷도 기본값으로 채운다', () => {
    const app = deriveApp({ ok: true, error: null, data: { active: { d7: 3 } } })
    expect(app.ok).toBe(true)
    expect(app.active).toMatchObject({ today: null, d7: 3, d28: null })
    expect(app.analysis.d7.completeRate).toBeNull()
    expect(app.realtimeUsers).toBeNull()
  })
})

describe('timezoneLabel', () => {
  it('Etc/GMT-9 는 KST 로 읽는다', () => {
    expect(timezoneLabel('Etc/GMT-9')).toBe('KST')
    expect(timezoneLabel('Asia/Seoul')).toBe('KST')
    expect(timezoneLabel('America/Los_Angeles')).toBe('America/Los_Angeles')
    expect(timezoneLabel(undefined)).toBe('속성 시간대')
  })
})
