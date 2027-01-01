import { experimental_AstroContainer as AstroContainer } from 'astro/container'
import { afterEach, describe, expect, it, vi } from 'vitest'
import Features from '../pages/ops/features.astro'
import Overview from '../pages/ops/index.astro'
import Users from '../pages/ops/users.astro'
import { row, snapshot } from '../test/snapshot'
import { readSnapshot } from './ops-data'

vi.mock('./ops-data', async (original) => ({ ...(await original<typeof import('./ops-data')>()), readSnapshot: vi.fn() }))

const container = await AstroContainer.create()
const request = new Request('https://ops.example.com/ops')
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const used = (feature: string, created_at: string, actor = '배우 a') => ({
  activity_id: `${feature}:${created_at}`, feature, created_at, actor, signup_at: '2026-09-22T00:00:00Z', platform: '앱', device: 'iOS 앱', status: 'completed', is_team: false,
})
const open = async (core: object, { search = '', stale = null as string | null } = {}) => {
  vi.useFakeTimers({ now: new Date('2026-09-24T14:20:00+09:00'), toFake: ['Date'] })
  vi.mocked(readSnapshot).mockResolvedValue({ snapshot: snapshot([row({})], { core: { as_of: '2026-09-24T14:20+09:00', source: 'live', ...core } }) as never, snapshotStale: stale })
  return container.renderToString(Overview, { request: new Request(`https://ops.example.com/ops${search}`) }).finally(() => vi.useRealTimers())
}
/** 숫자 줄: 이름, 값, 앞 기간. */
const values = (html: string) => [...html.matchAll(/<dt[^>]*>([^<]*)<\/dt><dd[^>]*>([^<]*)<\/dd><dd[^>]*>([^<]*)/g)].map(([, ...cells]) => cells.join(' / '))

describe('오늘', () => {
  const activity_rows = [
    used('coaching', '2026-09-24T03:00:00Z'), used('reading', '2026-09-23T05:00:00Z'), used('challenge', '2026-09-20T05:00:00Z', '배우 b'), used('reading', '2026-09-15T05:00:00Z', '배우 c'),
  ]
  const signup_rows = [{ actor: '배우 a', signup_at: '2026-09-22T00:00:00Z' }, { actor: '배우 b', signup_at: '2026-09-12T00:00:00Z' }]

  it('세 기능을 합쳐 이번 주와 앞 주를 센다. 같은 배우는 한 사람이다', async () => {
    const html = await open({ activity_rows, signup_rows })
    expect(values(html)).toEqual(['연습한 배우 / 2명 / 앞 주 1명', '두 번 이상 온 배우 / 1명 / 앞 주 0명', '연습 횟수 / 3번 / 앞 주 1번', '새로 가입 / 1명 / 앞 주 1명'])
    for (const text of ['9월 24일 목요일 · 14:20에 받은 숫자', '9월 18일부터 오늘까지', '날마다 연습한 배우 수']) expect(html).toContain(text)
  })

  it('고른 기간으로 세고 바로 앞 같은 길이와 견준다', async () => {
    expect(values(await open({ activity_rows, signup_rows }, { search: '?from=2026-09-15&to=2026-09-15' }))[0]).toBe('연습한 배우 / 1명 / 앞 1일 0명')
  })

  it('이름이 나오는 칸은 굽지 않고 따로 받을 주소만 둔다', async () => {
    const html = await open({ activity_rows, signup_rows })
    for (const part of ['/ops/parts/todos', '/ops/parts/recent']) expect(html).toContain(`data-part="${part}"`)
    expect(html).not.toContain('배우 a')
  })

  it('연습 기록을 못 받으면 코칭 숫자로 대신하지 않고 모른다고 적는다', async () => {
    const html = await open({})
    expect(values(html)).toEqual(['연습한 배우 / — / 앞 주 —', '두 번 이상 온 배우 / — / 앞 주 —', '연습 횟수 / — / 앞 주 —', '새로 가입 / — / 앞 주 —'])
    expect(html).toContain('연습 기록을 받지 못해 그리지 못했어요')
  })

  it('운영 숫자를 못 받았으면 언제 것인지 적는다. 백업은 그날이 덜 찼으므로 전날까지 센다', async () => {
    const html = await open({ activity_rows, signup_rows, source: 'backup', as_of: '2026-09-24T04:00+09:00', live_error: 'boom' })
    expect(html).toContain('지금 숫자를 받지 못했어요. 오늘 04:00에 받은 숫자를 보여 드려요.')
    expect(html).toContain('9월 17일부터 어제까지')
  })

  it('모아 둔 자료만 못 읽고 숫자는 방금 셌으면 옛 숫자라고 하지 않는다', async () => {
    expect(await open({ activity_rows, signup_rows }, { stale: 'GitHub가 10초 안에 답하지 않음' })).not.toContain('지금 숫자를 받지 못했어요')
  })
})

it('뺀 팀이 지금 목록과 다르면 숫자 대신 까닭을 보인다', async () => {
  const { sections, ...rest } = snapshot([row({})])
  const core = { ok: false, error: '숨김', error_code: 'core_team_actor_exclusion_mismatch', data: null }
  vi.mocked(readSnapshot).mockResolvedValue({ snapshot: { ...rest, sections: { ...sections, core } } as never, snapshotStale: null })
  const html = await container.renderToString(Overview, { request })
  expect(html).toContain('빼야 할 팀 계정이 바뀌어서')
  expect(values(html)[0]).toBe('연습한 배우 / — / 앞 주 —')
})

describe('다시 받기', () => {
  const press = async (search: string, collector: () => Promise<Response>) => {
    vi.stubEnv('OPS_COLLECT_URL', 'https://collect.example.com/')
    vi.stubEnv('OPS_TRIGGER_SECRET', 'secret')
    const fetched = vi.fn(collector)
    vi.stubGlobal('fetch', fetched)
    const form = new FormData()
    form.set('action', 'refresh')
    const response = await container.renderToResponse(Overview, { request: new Request(`https://ops.example.com/ops${search}`), locals: { form } })
    expect(fetched).toHaveBeenCalledWith('https://collect.example.com/', expect.objectContaining({ method: 'POST', headers: { 'X-Ops-Secret': 'secret' }, redirect: 'error', signal: expect.any(AbortSignal) }))
    return response.headers.get('Location')
  }

  it('수집기에 알리고, 고른 기간을 지킨 채 결과를 들고 돌아온다', async () => {
    expect(await press('?p=28', async () => new Response())).toBe('/ops?p=28&requested=1')
    expect(await press('', async () => new Response(null, { status: 503 }))).toBe('/ops?requested=fail')
    expect(await press('?requested=1', async () => { throw new Error('끊김') })).toBe('/ops?requested=fail')
  })
})

it('칸만 바꿔 끼우는 카드(partial-nav.ts)는 저마다 id 가 있다', async () => {
  vi.stubGlobal('fetch', async () => { throw new Error('끊김') })
  vi.mocked(readSnapshot).mockResolvedValue({ snapshot: snapshot([row({})], { core: { signup_rows: [row({})] } }) as never, snapshotStale: null })
  const ids = []
  for (const Page of [Users, Features]) {
    const html = await container.renderToString(Page, { request })
    ids.push((html.match(/<[^>]* data-partial[^>]*>/g) ?? []).map((tag) => tag.match(/ id="([^"]+)"/)?.[1]))
  }
  expect(ids).toEqual([['retention', 'grouped'], ['feedback']])
})
