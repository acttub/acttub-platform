import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { keptFrom, readSpend, USD_KRW } from './spend'

const NOW = Date.parse('2026-12-25T14:20:00+09:00')
const asked: any[] = []
const answer = (hours: object[]) => vi.fn<typeof fetch>(async (input) => {
  const query = JSON.parse(new URL(String(input)).searchParams.get('query')!)
  asked.push(query)
  return Response.json({ data: query.timeDimension ? hours : [
    { name: 'coach.turn', level: 'DEFAULT', count_count: '10', sum_totalCost: '2' }, { name: 'coach.turn', level: 'ERROR', count_count: '1', sum_totalCost: null }, { name: 'coach.route', level: 'DEFAULT', count_count: '4', sum_totalCost: '1' },
    { name: 'voice', level: 'DEFAULT', count_count: '7', sum_totalCost: '0' }, { name: 'new.step', level: 'DEFAULT', count_count: '1', sum_totalCost: '5' },
  ] })
})
beforeEach(() => {
  asked.length = 0
  for (const [name, value] of [['LANGFUSE_HOST', 'https://example.test'], ['LANGFUSE_PUBLIC_KEY', 'pk'], ['LANGFUSE_SECRET_KEY', 'sk']]) vi.stubEnv(name, value)
})
afterEach(() => { vi.unstubAllEnvs() })
const read = async (hours: object[]) => {
  const result = await readSpend([{ from: '2026-12-24', to: '2026-12-25' }], { now: NOW, fetchImpl: answer(hours) })
  if (!result.ok) throw new Error(result.error)
  return result.spends[0]
}

it('단계를 하는 일로 묶어 쓴 돈이 많은 것부터 적는다. 요금을 모르는 일도 부른 횟수로 남는다', async () => {
  const spend = await read([])
  expect(spend).toMatchObject({ won: 8 * USD_KRW, calls: 23, failed: 1 })
  expect(spend.jobs).toEqual([{ name: 'new.step', won: 5 * USD_KRW, calls: 1 }, { name: '코치의 물음', won: 3 * USD_KRW, calls: 15 }, { name: '상대역 목소리', won: 0, calls: 7 }])
})

it('시간마다 받은 돈을 한국 날짜로 모은다', async () => {
  const { daily } = await read([{ time_dimension: '2026-12-24 14:00:00', sum_totalCost: '1' }, { time_dimension: '2026-12-24T15:00:00Z', sum_totalCost: '2' }, { time_dimension: '2026-12-25 02:00:00', sum_totalCost: '3' }])
  expect(daily).toEqual([USD_KRW, 5 * USD_KRW])
  expect((await read([{ time: '모르는 모양', sum_totalCost: '1' }])).daily).toBeNull()
})

it('한국 날짜로 끊어 묻고 시험으로 부른 것은 뺀다', async () => {
  await read([])
  expect(asked).toHaveLength(2)
  for (const query of asked) expect(query).toMatchObject({ fromTimestamp: '2026-12-23T15:00:00.000Z', toTimestamp: new Date(NOW).toISOString(), filters: [{ column: 'environment', operator: 'none of', value: ['dev', 'local', 'test'] }] })
})

it('못 읽으면 0원이 아니라 까닭을 준다. 기록은 오늘까지 28일이 남는다', async () => {
  expect(await readSpend([{ from: '2026-12-24', to: '2026-12-25' }], { now: NOW, fetchImpl: async () => new Response('비밀', { status: 401 }) })).toMatchObject({ ok: false, error: 'HTTP 401 (metrics)' })
  expect(keptFrom('2026-12-25')).toBe('2026-11-28')
})
