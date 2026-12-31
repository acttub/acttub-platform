import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { deriveGrouped, parseGroupParams } from './grouped'

describe('grouped', () => {
  const rows = [
    row({ actor: 'a', platform: '앱', created_at: '2026-09-23T03:00:00+00:00', nth: 2, total: 2 }),
    row({ actor: 'a', platform: '앱', created_at: '2026-09-22T03:00:00+00:00', nth: 1, total: 2 }),
    row({ actor: 'b', platform: '웹', device: '맥', created_at: '2026-09-22T05:00:00+00:00', coach_status: 'open' }),
  ]
  it('주소 값이 이상하면 기본값, 가입은 앱/웹으로만 묶는다', () => {
    expect(parseGroupParams(new URLSearchParams('g_by=zzz&g_unit=month'))).toEqual({ metric: 'actors', unit: 'week', by: 'platform', platform: 'all' })
    expect(parseGroupParams(new URLSearchParams('g_metric=signups&g_by=device')).by).toBe('platform')
  })
  it('사람은 한 칸에 한 번만 센다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_by=platform')))
    expect(data.labels).toHaveLength(10)
    expect(data.groups.map((g) => [g.name, g.recent])).toEqual([['앱', 1], ['웹', 1]])
  })
  it('세션은 건수로, 대화 결과로 묶는다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_metric=sessions&g_by=outcome')))
    expect(data.groups.map((g) => [g.name, g.total])).toEqual([['마무리', 2], ['대화 중 멈춤', 1]])
  })
  it('플랫폼으로 거른다', () => {
    const data = deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_metric=sessions&g_by=device&g_plat=웹')))
    expect(data.groups.map((g) => g.name)).toEqual(['맥'])
  })
  it('일 단위는 42칸', () => {
    expect(deriveGrouped(snapshot(rows), parseGroupParams(new URLSearchParams('g_unit=day'))).labels).toHaveLength(42)
  })
})
