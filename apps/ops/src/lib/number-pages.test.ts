/** 숫자 화면(이용, 유입, 의견, 시스템)을 그려 본다. 셈은 저마다의 시험이 본다. */
import { experimental_AstroContainer as AstroContainer } from 'astro/container'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Acquisition from '../pages/ops/acquisition.astro'
import Feedback from '../pages/ops/feedback.astro'
import System from '../pages/ops/system.astro'
import Use from '../pages/ops/use.astro'
import { row, snapshot } from '../test/snapshot'
import { readSnapshot } from './ops-data'
import { readStoredSnapshot } from './snapshot-source'
import { readStoreReviews } from './store-reviews'

vi.mock('./ops-data', async (original) => ({ ...(await original<typeof import('./ops-data')>()), readSnapshot: vi.fn() }))
vi.mock('./snapshot-source', () => ({ readStoredSnapshot: vi.fn(), requestCollect: vi.fn() }))
vi.mock('./store-reviews', async (original) => ({ ...(await original<typeof import('./store-reviews')>()), readStoreReviews: vi.fn() }))

const NOW = Date.parse('2026-12-25T14:20:00+09:00')
const at = (hours: number) => new Date(NOW + hours * 3_600_000).toISOString()
const container = await AstroContainer.create()
/** 화면에 보이는 글만. */
const open = async (Page: Parameters<typeof container.renderToString>[0], path: string) =>
  (await container.renderToString(Page, { request: new Request(`https://ops.example.com/ops/${path}`) })).split('</nav>').slice(1).join(' ').replace(/<(style|script)[\s\S]*?<\/\1>|<[^>]*>/g, ' ').replace(/\s+/g, ' ')
const store = (name: string, status = 'ok', reviews: object[] = []) => ({ store: name, status, reviews, fetchedAt: at(0), ratingSummary: status === 'ok' ? { average: 4, ratingCount: 2 } : null })

let sections: object
let api: (path: string) => Response
beforeEach(() => {
  vi.useFakeTimers({ now: NOW, toFake: ['Date'] })
  vi.stubEnv('ACTTUB_API_BASE', 'https://api.example.test')
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', 'token')
  sections = { ads: { ok: true, data: { ads: [], daily: [] } }, social: { ok: true, data: {} } }
  api = (path) => Response.json(path.endsWith('/feedback') ? { items: [], next_cursor: null } : {})
  vi.stubGlobal('fetch', vi.fn(async (input: string | URL) => { const url = new URL(input); return url.hostname === 'api.example.test' ? api(url.pathname) : new Response('x', { status: 500 }) }))
  vi.mocked(readSnapshot).mockImplementation(async () => ({ snapshot: { ...snapshot([row({})], { core: { source: 'live', as_of: at(0), signup_rows: [], activity_rows: [] }, sections }), generated_at: at(-0.1) } as never, snapshotStale: null }))
  vi.mocked(readStoreReviews).mockResolvedValue({ sources: [store('app_store'), store('google_play')] } as never)
  vi.mocked(readStoredSnapshot).mockResolvedValue({ generated_at: at(-0.1), sections: { core: { ok: true, error: null, data: { as_of: at(-10) } } } })
})
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

describe('시스템', () => {
  it('늦은 자료가 있으면 다시 받기 단추를 보이고, 다 들어왔으면 보이지 않는다', async () => {
    expect(await open(System, 'system')).not.toContain('지금 다시 받기')
    sections = { ...sections, ads: { ok: true, data: { stale: true, fetched_at: at(-2) } } }
    const html = await open(System, 'system')
    for (const text of ['메타와 네이버 광고 자료가 두 시간째 안 들어와요', '지금 다시 받기', '두 시간째 안 옴']) expect(html).toContain(text)
  })
  it('스토어만 못 읽으면 다시 모으라고 하지 않는다', async () => {
    vi.mocked(readStoreReviews).mockResolvedValue({ sources: [store('app_store', 'error'), store('google_play')] } as never)
    const html = await open(System, 'system')
    expect(html).toContain('스토어 리뷰 자료가 안 들어와요')
    expect(html).not.toContain('지금 다시 받기')
  })
  it('저장본을 못 읽은 것은 늦은 것과 다르게 말한다. 수집기를 탓하지 않고, 바로 읽는 자료가 늦으면 그것은 따로 적는다', async () => {
    vi.mocked(readSnapshot).mockImplementation(async () => ({ snapshot: { ...snapshot([row({})], { core: { source: 'live', as_of: at(0) }, sections: {} }), generated_at: '1970-01-01T00:00:00+09:00' } as never, snapshotStale: 'GitHub 읽기 실패 (404)' }))
    vi.mocked(readStoredSnapshot).mockRejectedValue(new Error('GitHub 읽기 실패 (404)'))
    const html = await open(System, 'system')
    for (const text of ['모아 둔 자료를 읽지 못했어요', 'GitHub 열쇠가 끝났는지', '다른 화면은 괜찮아요']) expect(html).toContain(text)
    for (const text of ['맥이 켜져', '지금 다시 받기', '안 들어와요', '안 들어옴']) expect(html).not.toContain(text)
    expect(html.match(/못 읽음/g)).toHaveLength(3)
    api = () => new Response('{}', { status: 500 })
    const both = await open(System, 'system')
    for (const text of ['모아 둔 자료를 읽지 못했어요', '영상, 대화, 녹음, 구독 자료가 안 들어와요', 'Grafana에서 서버가 살아 있는지']) expect(both).toContain(text)
    for (const text of ['맥이 켜져', '다른 화면은 괜찮아요']) expect(both).not.toContain(text)
  })
  it('AI를 부른 기록을 못 읽으면 0원이라고 하지 않는다', async () => {
    const html = await open(System, 'system?tab=ai')
    expect(html).toContain('AI 비용을 불러오지 못했어요')
    expect(html).not.toContain('0원')
  })
  it('지워진 기간은 묻지 않고 그렇다고 적는다', async () => {
    expect(await open(System, 'system?tab=ai&p=2026-10-01~2026-10-02')).toContain('이 기간의 기록은 지워졌어요')
  })
})

describe('의견', () => {
  it('한 스토어를 못 읽어도 나머지는 보인다', async () => {
    vi.mocked(readStoreReviews).mockResolvedValue({ sources: [store('app_store', 'error'), store('google_play', 'ok', [{ id: 'r', rating: 3, title: null, text: '오래 걸려요', author: null, createdAt: at(-5) }])] } as never)
    const html = await open(Feedback, 'feedback')
    for (const text of ['App Store 리뷰를 읽지 못했어요', '오래 걸려요']) expect(html).toContain(text)
  })
  it('앱에서 남긴 말을 못 읽으면 남긴 사람이 없다고 하지 않는다', async () => {
    api = () => new Response('{}', { status: 500 })
    const html = await open(Feedback, 'feedback')
    expect(html).not.toContain('아직 없음')
  })
})

describe('이용과 유입', () => {
  it.each(['use', 'use?tab=coaching', 'use?tab=reading', 'use?tab=challenge'])('%s: 비어 있어도 그려진다', async (path) => {
    expect(await open(Use, path)).toContain('팀 계정은 뺐어요')
  })
  it.each(['acquisition', 'acquisition?tab=ads', 'acquisition?tab=posts'])('%s: 비어 있어도 그려지고 링크를 만들 수 있다', async (path) => {
    expect(await open(Acquisition, path)).toContain('링크 만들기')
  })
  it('운영 숫자를 못 받았으면 0명이라고 하지 않는다', async () => {
    vi.mocked(readSnapshot).mockResolvedValue({ snapshot: { generated_at: at(-0.1), sections: { core: { ok: false, error: '실패', data: null } } } as never, snapshotStale: null })
    for (const [Page, path] of [[Use, 'use'], [Acquisition, 'acquisition']] as const) expect(await open(Page, path), path).not.toMatch(/(^| )0명/)
  })
})
