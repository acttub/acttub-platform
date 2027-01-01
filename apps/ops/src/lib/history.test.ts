import { afterEach, expect, it, vi } from 'vitest'
import type { Actor } from './actors'
import { dayTitle, readHistory, type Kind } from './history'
import type { Use } from './uses'
import { fakeApi } from '../test/fake-api'

afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const use = (feature: Use['feature'], n: number, created_at: string) => ({ activity_id: `${feature}:0000000${n}-0000-4000-8000-000000000000`, feature, created_at, status: 'completed' }) as Use
const actor = {
  code: 'cccccccc', team: false, uses: [use('reading', 1, '2026-12-25T05:12:00Z'), use('challenge', 2, '2026-12-23T09:20:00Z')],
} as Actor
const core = { upload_rows: [] }
const history = (kind: Kind) => readHistory({ core }, actor, kind, new URLSearchParams())

it('고른 것만 날마다 묶어 최근 것부터 보인다', async () => {
  fakeApi(() => Response.json({}, { status: 503 }))
  const all = await history('all')
  expect(all.days.map(({ day, lines }) => [day, lines.map((line) => line.href)])).toEqual([
    ['2026-12-25', ['/ops/reading-sessions/00000001-0000-4000-8000-000000000000']], ['2026-12-23', ['/ops/challenge-videos/00000002-0000-4000-8000-000000000000']],
  ])
  expect((await history('reading')).page.total).toBe(1)
})

it('의견이나 제목을 못 받아도 한 것은 보이고, 모르는 수는 비운다', async () => {
  fakeApi(() => Response.json({}, { status: 503 }))
  const { days, sayError, openEntries } = await history('all')
  expect(days.flatMap(({ lines }) => lines.map((line) => line.title))).toEqual(['리딩', '챌린지 참여'])
  expect([sayError, openEntries]).toEqual([expect.any(String), null])
  expect((await history('reading')).sayError).toBeNull()
})

it('날 제목은 오늘과 어제만 그대로 부르고 나머지는 요일을 붙인다', () => {
  const now = Date.parse('2026-12-25T05:20:00Z')
  expect(['2026-12-25', '2026-12-24', '2026-12-23', '2025-12-31'].map((day) => dayTitle(day, now))).toEqual(['오늘', '어제', '12월 23일 수요일', '2025년 12월 31일 수요일'])
})
