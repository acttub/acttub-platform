import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { POST } from '../pages/ops/reports.json'
import { POST as setInquiry } from '../pages/ops/inquiries.json'

const id = (n: number) => `${String(n).padStart(8, '0')}-0000-4000-8000-000000000000`
const report = (key: string) => ({
  id: key, target_type: 'comment', target_id: id(100), reason: 'spam', note: null, status: 'reviewed', resolution: 'dismissed', reviewed_by: 'ops', reviewed_at: '2026-12-25T00:00:00Z', resolution_note: null, target_version: 1, current_version: 1,
  reported_text: '글', current_text: '글', target_state: 'visible', open_reports: 0, created_at: '2026-12-25T00:00:00Z', first_check_due: '2026-12-26T00:00:00Z', resolve_due: '2026-12-28T00:00:00Z',
})

let sent: { path: string; body: unknown }[]
let refuse: Record<string, [number, string]>
beforeEach(() => {
  sent = []
  refuse = {}
  vi.stubEnv('ACTTUB_API_BASE', 'https://api.example.test')
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', 'token')
  vi.stubGlobal('fetch', vi.fn(async (input: URL, init: RequestInit) => {
    const path = input.pathname.replace('/v2/admin', '')
    const body = JSON.parse(String(init.body))
    sent.push({ path, body })
    const key = path.split('/').at(-1)!
    if (refuse[key]) return Response.json({ detail: refuse[key][1] }, { status: refuse[key][0] })
    return Response.json(path.startsWith('/reports') ? report(key) : { id: key, category: 'usage', email: 'a@example.com', body: '글', status: body.status, created_at: '2026-12-25T00:00:00Z' })
  }))
})
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const press = async (run: typeof POST, body: unknown, origin = 'https://ops.example.com') => {
  const url = new URL('https://ops.example.com/ops/reports.json')
  const response = await run({ url, request: new Request(url, { method: 'POST', headers: { origin }, body: JSON.stringify(body) }) } as never) as Response
  return [response.status, await response.json()]
}

it('다시 보이게 하려면 그 대상에 남은 신고를 모두 풀어야 한다', async () => {
  refuse[id(2)] = [422, 'report_already_reviewed'] // 그사이 다른 사람이 정했다
  expect(await press(POST, { ids: [1, 2, 3].map(id).join(','), resolution: 'dismissed', note: ' 문제없음 ' })).toEqual([200, { done: '댓글을 다시 보이게 했어요', go: '/ops/reports' }])
  expect(sent.map((each) => each.path)).toEqual([1, 2, 3].map((n) => `/reports/${id(n)}`))
  expect(sent[0].body).toEqual({ resolution: 'dismissed', note: '문제없음', reviewer: 'ops' })
})

it('계속 숨기기는 한 번만 보낸다. 나머지는 서버가 함께 닫는다', async () => {
  expect(await press(POST, { ids: [1, 2].map(id).join(','), resolution: 'kept_hidden', note: '' })).toEqual([200, { done: '댓글을 계속 숨기기로 했어요', go: '/ops/reports' }])
  expect(sent).toEqual([{ path: `/reports/${id(1)}`, body: { resolution: 'kept_hidden', note: null, reviewer: 'ops' } }])
})

it('정하지 못했으면 까닭을 적고, 모르는 판정과 다른 사이트의 요청은 서버로 보내지 않는다', async () => {
  refuse[id(1)] = [422, 'report_already_reviewed']
  expect(await press(POST, { ids: id(1), resolution: 'dismissed', note: '' })).toEqual([422, { error: '이미 정한 신고예요. 목록을 다시 불러와 주세요.' }])
  sent = []
  expect((await press(POST, { ids: id(1), resolution: 'restored', note: '' }))[0]).toBe(400)
  expect((await press(POST, { ids: id(1), resolution: 'dismissed', note: '' }, 'https://evil.example.com'))[0]).toBe(403)
  expect(sent).toEqual([])
})

it('문의를 닫으면 되돌릴 값을 함께 준다', async () => {
  expect(await press(setInquiry, { id: id(7), status: 'closed' })).toEqual([200, { done: '문의를 닫았어요', undo: { id: id(7), status: 'open' }, go: '/ops/inquiries' }])
  expect(sent).toEqual([{ path: `/support/inquiries/${id(7)}`, body: { status: 'closed' } }])
})
