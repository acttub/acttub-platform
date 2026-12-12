import { describe, expect, it } from 'vitest'
import { deriveAllPage } from './all-page'
import type { Snapshot } from './ops-data'

const snapshot = (sections: Snapshot['sections']): Snapshot => ({
  generated_at: '2026-09-09T00:00:00Z',
  collector_version: 'test',
  sections,
})

describe('deriveAllPage', () => {
  it('sections가 비어 있어도 모든 탭의 기본 화면 모델을 만든다', () => {
    const data = deriveAllPage(snapshot({}))

    expect(data.sections.core.ok).toBe(false)
    expect(data.reachHint).toBe('미연결')
    expect(data.productHint).toBe('미연결')
    expect(data.dailyActive).toEqual([])
    expect(data.signupWithTeam.size).toBe(0)
  })

  it('대표 힌트와 기기 표 행을 같은 스냅샷에서 계산한다', () => {
    const data = deriveAllPage(snapshot({
      core: {
        ok: true,
        error: null,
        data: {
          active_7d: 9,
          gap_stated: 2,
          metrics: [
            { label: '가입자', total: 7, total_real: 6 },
            { label: '연습 세션', total: 5, total_real: 4 },
          ],
          devices: {
            signup: [
              { device: 'iPhone', users: 3 },
              { device: 'Android', users: 2 },
            ],
          },
          device_funnel: {
            by_device: [
              { device: 'iPhone', signups: 2, uploaded: 1, sessions: 1 },
              { device: 'Android', signups: 1, uploaded: 1, sessions: 0 },
            ],
          },
        },
      },
      edge: {
        ok: true,
        error: null,
        data: { yesterday: { devices: 12 }, days: [], today: null },
      },
      funnel: {
        ok: true,
        error: null,
        data: { click_totals: { yesterday: 5 }, clicks: [], visits: [] },
      },
    }))

    expect(data.reachHint).toBe('어제 코어 사람 12 · 코어 클릭 5')
    expect(data.productHint).toContain('놓친 생각 말함 2')
    expect(data.core.device_funnel.by_device).toHaveLength(2)
    expect(data.signupWithTeam.size).toBe(2)
  })
})
