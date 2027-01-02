import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { keptFrom, readFallbacks, readSpend, USD_KRW } from './spend'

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

const voices = async (rows: object[], stages: Record<string, number> | null) => {
  const fetchImpl = vi.fn<typeof fetch>(async (input) => {
    const query = JSON.parse(new URL(String(input)).searchParams.get('query')!)
    asked.push(query)
    const stage = query.filters.find((filter: any) => filter.key === 'stage')?.value
    if (stage && !stages) return new Response('', { status: 429 })
    return Response.json({ data: query.timeDimension ? [] : stage ? [{ count_count: stages![stage] ?? 0, sum_totalCost: stage === 'openrouter_paid' ? 0.5 : 0 }] : rows })
  })
  const result = await readSpend([{ from: '2026-12-25', to: '2026-12-25' }, { from: '2026-12-24', to: '2026-12-24' }], { now: NOW, fetchImpl })
  if (!result.ok) throw new Error(result.error)
  return result.spends
}
const FISH = { name: 'voice', level: 'DEFAULT', providedModelName: 'fish-audio/s3-pro', count_count: 9, sum_totalCost: 0 }
const GOOGLE = { name: 'voice', level: 'DEFAULT', providedModelName: 'gemini-3.8-flash-tts', count_count: 4, sum_totalCost: 0 }

it('상대역 목소리를 만든 곳별로 나눈다. 앞 기간은 나누지 않는다', async () => {
  const [now, before] = await voices([FISH, GOOGLE], { openrouter_free: 8, openrouter_paid: 1 })
  expect(now.voices).toEqual([
    { name: '오픈라우터 무료', free: true, won: 0, calls: 8 },
    { name: '오픈라우터 유료', free: false, won: 0.5 * USD_KRW, calls: 1 }, { name: '구글', free: false, won: 0, calls: 4 },
  ])
  expect(now.jobs[0].free).toBeUndefined()
  expect(before.voices).toBeNull()
  expect(asked).toHaveLength(6)
})

it('모두 무료로 만들었으면 요금을 모르는 일이 아니라 무료로 적는다', async () => {
  const [now] = await voices([FISH, { ...FISH, level: 'ERROR', count_count: 1 }], { openrouter_free: 9 })
  expect(now.jobs).toEqual([{ name: '상대역 목소리', won: 0, calls: 10, free: true }])
})

it('피시오디오로 만든 줄이 없으면 더 묻지 않고, 나눈 값만 못 읽으면 나머지는 그대로 준다', async () => {
  expect((await voices([GOOGLE], {}))[0].voices).toEqual([{ name: '구글', free: false, won: 0, calls: 4 }])
  expect(asked).toHaveLength(4)
  expect((await voices([FISH], null))[0]).toMatchObject({ calls: 9, voices: null })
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
  expect(await readSpend([{ from: '2026-12-24', to: '2026-12-25' }], { now: NOW, fetchImpl: async () => new Response('비밀', { status: 401 }) })).toMatchObject({ ok: false, error: '401' })
  expect(keptFrom('2026-12-25')).toBe('2026-11-28')
})

it('기기 목소리로 바뀐 줄을 앱 기록에서 센다. 없으면 0이고 못 모았으면 null 이다', () => {
  const app = (data: object, ok = true) => ({ generated_at: '2026-12-25T05:00:00Z', sections: { app: { ok, data } } })
  expect(readFallbacks(app({ events: [{ event: 'screen_view', today: 9, d7: 90 }, { event: 'reading_line_voice_fallback', today: 2, d7: 14 }] }))).toEqual({ today: 2, week: 14 })
  expect(readFallbacks(app({ events: [{ event: 'screen_view', today: 9, d7: 90 }] }))).toEqual({ today: 0, week: 0 })
  expect(readFallbacks(app({ events: [] }, false))).toBeNull()
  expect(readFallbacks(app({}))).toBeNull()
})
