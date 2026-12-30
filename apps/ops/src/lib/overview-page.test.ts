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

describe('개요 화면', () => {
  const open = (core: object) => {
    vi.mocked(readSnapshot).mockResolvedValue({ snapshot: snapshot([row({})], { core }) as never, snapshotStale: null })
    return container.renderToString(Overview, { request })
  }
  const values = (html: string) => [...html.matchAll(/class="kpi-value"[^>]*>([^<]*)/g)].map(([, value]) => value)
  const used = (feature: string, created_at: string) => ({
    activity_id: `${feature}:1`, feature, created_at, actor: '배우 a', signup_at: '2026-09-22T00:00:00Z', platform: '앱', device: 'iOS 앱', status: 'completed', is_team: false,
  })

  it('여섯 숫자 칸·추이·퍼널·배우 표를 세 기능을 합친 기록으로 그린다', async () => {
    const html = await open({ activity_rows: [used('coaching', '2026-09-23T03:00:00Z'), used('reading', '2026-09-23T05:00:00Z')] })
    expect(values(html)).toEqual(['1', '1', '2', '—', '—%', '—'])
    for (const id of ['trend', 'funnels', 'actors', 'alerts']) expect(html).toContain(`id="${id}-title"`)
    for (const href of ['/ops?unit=week', '/ops/coaching', '/ops/reading', '/ops/challenges']) expect(html).toContain(`href="${href}"`)
    expect(html).toContain('같은 배우는 기능 간에도 한 명')
    expect(html).toContain('종합 · 이번 주 이용한 배우 · 1명')
    expect(html).toContain('코칭 1 · 리딩 1 · 챌린지 0')
  })

  it('통합 기록을 못 받으면 코칭 숫자로 대신하지 않고 모른다고 적는다', async () => {
    const html = await open({})
    expect(html).toContain('통합 지표는 —로 표시하며 코칭 숫자로 대신하지 않습니다')
    expect(values(html)).toEqual(['—', '—', '—', '—', '—%', '—'])
    for (const text of ['통합 이용 기록을 받지 못했습니다.', '통합 이용 기록을 읽지 못했다', '이번 주 이용한 배우 · —명']) expect(html).toContain(text)
  })
})

it('뺀 팀이 지금 목록과 다르면 숫자 대신 까닭과 다시 수집 단추만 보인다', async () => {
  const { sections, ...rest } = snapshot([row({})])
  const core = { ok: false, error: '숨김', error_code: 'core_team_actor_exclusion_mismatch', data: null }
  vi.mocked(readSnapshot).mockResolvedValue({ snapshot: { ...rest, sections: { ...sections, core } } as never, snapshotStale: null })
  const html = await container.renderToString(Overview, { request })
  for (const text of ['코어 지표 숨김', '코어 지표를 잠시 숨겼습니다', '팀 제외 목록이 백업 집계에 반영되지 않아 지표를 잠시 숨겼습니다. 운영 데이터가 복구되거나 새 백업이 수집되면 다시 표시됩니다.', '지금 다시 수집']) expect(html).toContain(text)
  for (const text of ['kpi-value', 'id="trend', '팀 계정 제외']) expect(html).not.toContain(text)
})

describe('지금 다시 수집', () => {
  const press = async (unit: string, collector: () => Promise<Response>) => {
    vi.stubEnv('OPS_COLLECT_URL', 'https://collect.example.com/')
    vi.stubEnv('OPS_TRIGGER_SECRET', 'secret')
    const fetched = vi.fn(collector)
    vi.stubGlobal('fetch', fetched)
    const form = new FormData()
    form.set('action', 'refresh')
    form.set('unit', unit)
    const response = await container.renderToResponse(Overview, { request, locals: { form } })
    expect(fetched).toHaveBeenCalledWith('https://collect.example.com/', expect.objectContaining({ method: 'POST', headers: { 'X-Ops-Secret': 'secret' }, redirect: 'error', signal: expect.any(AbortSignal) }))
    return response.headers.get('Location')
  }

  it('수집기에 알리고, 고른 단위를 지킨 채 결과를 들고 돌아온다', async () => {
    expect(await press('week', async () => new Response())).toBe('/ops?unit=week&requested=1')
    expect(await press('day', async () => new Response(null, { status: 503 }))).toBe('/ops?requested=fail')
    expect(await press('이상한 값', async () => { throw new Error('끊김') })).toBe('/ops?requested=fail')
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
