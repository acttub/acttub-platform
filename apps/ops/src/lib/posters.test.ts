import { afterEach, describe, expect, it, vi } from 'vitest'
import { POST as postImage } from '../pages/ops/poster-image.json'
import { POST } from '../pages/ops/posters.json'
import { fakeApi } from '../test/fake-api'
import { press } from '../test/press'
import { readPosters, spanOf, toWhom, type Poster } from './posters'

const ID = '0000000a-0000-4000-8000-00000000000a'
const NOW = Date.parse('2026-12-25T05:20:00Z')
const poster: Poster = {
  id: ID, active: true, starts_at: null, ends_at: null, platforms: ['ios', 'android'], locale: null, min_app_version: null,
  frequency: 'daily', audience: 'all', title: '잠깐 쉬어요', body: null, image: null, cta_label: null, cta_action: 'none', cta_target: null,
}
const row = (over: Partial<Poster> = {}) => ({ ...poster, ...over })
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals(); vi.useRealTimers() })

describe('목록에 적는 글', () => {
  it('보이는 기간은 한국 날짜로 적고, 0시에 끝나면 전날까지로 적는다', () => {
    const span = (starts_at: string | null, ends_at: string | null) => spanOf(row({ starts_at, ends_at }), NOW)
    expect(span('2026-12-23T15:00:00Z', '2027-01-01T15:00:00Z')).toBe('12월 24일 – 1월 1일')
    expect(span('2026-12-23T15:00:00Z', '2026-12-26T19:00:00Z')).toBe('12월 24일 – 12월 27일')
    expect([span(null, null), span('2026-11-20T00:00:00Z', null), span('2026-12-25T15:00:00Z', null), span(null, '2026-12-27T15:00:00Z')]).toEqual(['끝나는 날 없음', '끝나는 날 없음', '12월 26일부터', '12월 27일까지'])
  })
  it('누구에게 보이는지는 좁힌 것만 적는다', () => {
    expect([toWhom(row()), toWhom(row({ audience: 'cloud_voice_off' })), toWhom(row({ platforms: ['ios'], locale: 'en', min_app_version: '1.2.1' }))]).toEqual(['모두', '아직 켜지 않은 사람', 'iPhone · 영어로 쓰는 사람 · 1.2.1부터'])
  })
  it('모르는 값이 오면 빈 목록으로 보이지 않고 읽지 못했다고 알린다', async () => {
    fakeApi({ posters: [{ ...poster, frequency: 'weekly' }] })
    await expect(readPosters()).rejects.toThrow('읽지 못했어요')
  })
})

describe('켜고 끄기', () => {
  const turn = async (sent: object, answer: Partial<Poster>) => {
    vi.useFakeTimers({ now: NOW, toFake: ['Date'] })
    const { call } = fakeApi(row(answer))
    const [status, done] = await press(POST, sent)
    return { status, done, sent: [call().init.method, call().url.pathname, JSON.parse(String(call().init.body))] }
  }
  it('켜면 언제부터 보이는지 알리고, 되돌리면 끈다', async () => {
    const { status, done, sent } = await turn({ id: ID, on: '1' }, { starts_at: '2026-12-25T15:00:00Z' })
    expect([status, done, sent]).toEqual([200, { done: '공지를 켰어요. 12월 26일부터 보여요', undo: { id: ID } }, ['PATCH', `/v2/admin/posters/${ID}`, { active: true }]])
    const undone = await turn(done.undo, { active: false })
    expect([undone.done, undone.sent[2]]).toEqual([{ done: '공지를 껐어요', undo: { id: ID, on: '1' } }, { active: false }])
  })
  it('기간이 끝난 공지를 켜면 앱에 안 보인다고 알린다', async () => {
    expect((await turn({ id: ID, on: '1' }, { ends_at: '2026-10-02T15:00:00Z' })).done.done).toContain('앱에는 안 보여요')
    expect((await turn({ id: ID, on: '1' }, {})).done.done).toBe('공지를 켰어요. 지금부터 보여요')
  })
})

describe('만들고 고치기', () => {
  const sent = {
    request_id: ID, title: ' 잠깐 쉬어요 ', body: '', picture: 'acty', image: '', cta_action: 'none', platforms: ['ios', 'android'], frequency: 'daily',
    starts_at: '2026-12-26T00:00', ends_at: '2026-12-27T04:00', active: '',
  }
  const save = async (change: object, answer: Partial<Poster> = {}) => {
    const { api, call } = fakeApi(row(answer))
    const answered = await press(POST, { ...sent, ...change })
    return { answered, api, body: api.mock.calls.length ? JSON.parse(String(call().init.body)) : null, to: api.mock.calls.length && `${call().init.method} ${call().url.pathname}` }
  }
  it('적은 것을 서버의 모양으로 바꿔 보내고, 꺼 둔 채 저장하면 꺼진 것으로 간다', async () => {
    const { answered, body, to } = await save({}, { active: false })
    expect([answered, to]).toEqual([[200, { done: '꺼 둔 채 저장했어요', go: '/ops/posters?tab=off' }], 'POST /v2/admin/posters'])
    expect(body).toMatchObject({
      title: '잠깐 쉬어요', body: null, image: 'asset:mascot-reading', active: false, platforms: ['ios', 'android'], locale: null, min_app_version: null, audience: 'all',
      starts_at: '2026-12-26T00:00:00+09:00', ends_at: '2026-12-27T04:00:00+09:00', cta_action: 'none', cta_label: null, cta_target: null,
    })
    expect(body.slug).toMatch(/^notice-\d{4}-\d\d-\d\d-0000000a$/)
    // 서버는 모르는 칸이 있으면 받지 않는다.
    expect(Object.keys(body).filter((key) => !['slug', 'active', 'starts_at', 'ends_at', 'platforms', 'locale', 'min_app_version', 'frequency', 'audience', 'title', 'body', 'image', 'cta_label', 'cta_action', 'cta_target'].includes(key))).toEqual([])
  })
  it('고품질 목소리를 켜는 공지는 아직 켜지 않은 사람에게만 보이고, 갈 곳은 보내지 않는다', async () => {
    const { body } = await save({ cta_action: 'cloud_voice_enable', cta_label: '켜기', cta_target: '/x' })
    expect([body.audience, body.cta_label, body.cta_target]).toEqual(['cloud_voice_off', '켜기', null])
  })
  it('고칠 때는 여기서 다루지 않는 칸과 이름을 보내지 않고, 버튼을 그대로 두면 보이는 사람도 그대로 둔다', async () => {
    const edit = { id: ID, was_action: 'none', audience: 'cloud_voice_off', active: '1' }
    const kept = await save(edit)
    expect([kept.to, kept.body.audience, kept.answered[1].go]).toEqual([`PATCH /v2/admin/posters/${ID}`, 'cloud_voice_off', '/ops/posters'])
    for (const key of ['slug', 'badge', 'footnote', 'audio', 'priority']) expect(kept.body).not.toHaveProperty(key)
    expect((await save({ ...edit, was_action: 'cloud_voice_enable' })).body.audience).toBe('all')
  })
  it.each([
    [{ title: ' ' }, '공지 제목을 적어 주세요.'], [{ platforms: undefined }, 'iPhone과 안드로이드 가운데 하나는 골라 주세요.'], [{ picture: 'upload' }, '올릴 그림을 골라 주세요.'],
    [{ cta_action: 'route', cta_target: '/reading' }, '버튼에 적을 글을 적어 주세요.'], [{ cta_action: 'route', cta_label: '가기', cta_target: 'reading' }, '앱 화면 주소는 / 로 시작해요. 예: /reading'],
    [{ cta_action: 'url', cta_label: '가기', cta_target: 'http://a.example' }, '웹 주소는 https:// 로 시작해요.'], [{ cta_action: 'url', cta_label: '가기', cta_target: 'https://' }, '웹 주소는 https:// 로 시작해요.'],
    [{ newer: '1', min_app_version: '최신' }, '몇 버전부터인지 적어 주세요. 예: 1.2.1'], [{ ends_at: '2026-12-25T23:00' }, '끝나는 때가 시작하는 때보다 앞이에요.'],
  ])('고쳐야 할 것은 서버로 보내지 않고 알린다: %o', async (change, error) => {
    const { answered, api } = await save(change)
    expect(answered).toEqual([422, { error }])
    expect(api).not.toHaveBeenCalled()
  })
  it('같은 것을 두 번 보내면 이미 저장됐다고 알린다', async () => {
    fakeApi({ detail: 'duplicate_poster' }, { status: 422 })
    expect(await press(POST, sent)).toEqual([422, { error: '조금 전에 누른 것으로 이미 저장됐어요. 공지 목록을 확인해 주세요.' }])
  })
})

it('그림은 서버가 대신 올리고 이름만 돌려준다. 저장 주소는 화면에 주지 않는다', async () => {
  const { api } = fakeApi((init: RequestInit) => (init.method === 'PUT' ? new Response(null) : Response.json({ key: 'posters/a.png', upload_url: 'https://store.example.test/put', expires_in: 600 })))
  const send = async (type: string) => {
    const url = new URL('https://ops.example.com/ops/poster-image.json')
    const response = await postImage({ url, request: new Request(url, { method: 'POST', headers: { 'Content-Type': type }, body: new Uint8Array(4).fill(1) }) } as never) as Response
    return [response.status, await response.json()]
  }
  expect(await send('image/png')).toEqual([200, { key: 'posters/a.png' }])
  expect(JSON.parse(String(api.mock.calls[0][1]!.body))).toEqual({ content_type: 'image/png', size_bytes: 4 })
  expect([String(api.mock.calls[1][0]), api.mock.calls[1][1]!.method]).toEqual(['https://store.example.test/put', 'PUT'])
  expect((await send('image/gif'))[0]).toBe(415)
})
