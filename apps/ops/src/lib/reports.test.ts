import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Reports from '../pages/ops/reports.astro'
import { POST } from '../pages/ops/reports.json'
import { POST as setInquiry } from '../pages/ops/inquiries.json'
import { press } from '../test/press'
import { draw, newWindow } from '../test/screen'
import { valuesOf } from './act'

const id = (n: number) => `${String(n).padStart(8, '0')}-0000-4000-8000-000000000000`
const report = (key: string, more: object = {}) => ({
  id: key, target_type: 'comment', target_id: id(100), reason: 'spam', note: null, status: 'received', resolution: null, reviewed_by: null, reviewed_at: null, resolution_note: null, target_version: 1, current_version: 1,
  reported_text: '글', current_text: '글', target_state: 'hidden', open_reports: 1, created_at: '2026-12-25T00:00:00Z', first_check_due: '2026-12-26T00:00:00Z', resolve_due: '2026-12-28T00:00:00Z', ...more,
})
type Row = ReturnType<typeof report>

/** 서버의 판정(ReportRepository.resolve). 대상은 하나뿐이다. */
let rows: Row[]
/** 배우가 나만 보기로 둔 참여작은 풀려도 남에게 안 보이고, 전에 숨기기로 한 참여작은 풀리지 않는다. */
let released: string
function resolve(key: string, resolution: string): Response {
  const row = rows.find((each) => each.id === key)!
  if (row.status === 'reviewed') return Response.json({ detail: 'report_already_reviewed' }, { status: 422 })
  for (const each of rows) if (each === row || resolution === 'kept_hidden') Object.assign(each, { status: 'reviewed', resolution })
  const { target_type: type, target_state: state } = row
  const open = rows.filter((each) => each.status === 'received').length
  const next = resolution === 'kept_hidden' ? (type === 'entry' && ['public', 'private'].includes(state) ? 'hidden_by_report' : state)
    : !open && (type === 'challenge' ? state === 'review' : ['hidden', 'hidden_by_report'].includes(state)) ? released : state
  for (const each of rows) Object.assign(each, { target_state: next, open_reports: open })
  return Response.json(row)
}

let sent: { path: string; body: any }[]
beforeEach(() => {
  sent = []
  released = 'visible'
  rows = [1, 2, 3].map((n) => report(id(n)))
  vi.stubEnv('ACTTUB_API_BASE', 'https://api.example.test')
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', 'token')
  vi.stubGlobal('fetch', vi.fn(async (input: URL, init: RequestInit = {}) => {
    const path = input.pathname.replace('/v2/admin', '')
    if (path === '/reports') {
      // 서버처럼 받은 차례대로 50개씩 준다.
      const from = Number(input.searchParams.get('cursor') ?? 0), all = rows.filter((row) => row.status === input.searchParams.get('status'))
      return Response.json({ reports: all.slice(from, from + 50), next_cursor: all.length > from + 50 ? String(from + 50) : null })
    }
    if (init.method !== 'PATCH') return new Response('{}', { status: 500 })
    const body = JSON.parse(String(init.body)), key = path.split('/').at(-1)!
    sent.push({ path, body })
    return path.startsWith('/reports') ? resolve(key, body.resolution) : Response.json({ id: key, category: 'usage', email: 'a@example.com', body: '글', status: body.status, created_at: '2026-12-25T00:00:00Z' })
  }))
})
afterEach(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const words = (element: Element | null | undefined) => element?.textContent?.replace(/\s+/g, ' ').trim() ?? null
const tone = (button: Element) => ['main', 'danger'].find((name) => button.classList.contains(name)) ?? ''
const open = async (path = '/ops/reports') => {
  newWindow(path)
  await draw(Reports, { request: new Request(`https://ops.example.com${path}`) })
}
/** 고른 신고의 단추를 차례로: [글, 색, 묻는 말, 설명, 묻는 창의 단추 색, 보내는 단추]. 묻지 않는 단추는 바로 보낸다. */
const buttons = () => [...document.querySelectorAll<HTMLElement>('.decide > .row button')].map((button) => {
  const dialog = button.dataset.open ? document.getElementById(button.dataset.open) : null
  const go = dialog?.querySelector<HTMLElement>('[name=resolution]') ?? button
  return { label: words(button), tone: tone(button), ask: words(dialog?.querySelector('h2')), detail: words(dialog?.querySelector('p')), go }
})

const ONCE = '한 번 정하면 이 신고는 다시 열 수 없어요.'
type Press = [label: string, tone: string, ask: string | null, detail: string | null, confirm: string, send: string, done: string, after: string]
const CASES: [type: string, state: string, now: string, presses: Press[], hint?: string][] = [
  ['entry', 'public', '지금 공개돼 있어요', [
    ['숨기기', '', '이 참여작을 숨길까요?', '누르면 앱에서 바로 사라져요. 여기서는 되돌릴 수 없고, 올린 배우에게는 「확인 중」으로 보여요.', 'danger', 'kept_hidden', '참여작을 숨겼어요', 'hidden_by_report'],
    ['그대로 두기', 'main', '이 참여작을 그대로 둘까요?', `${ONCE} 참여작은 지금처럼 앱에 보여요.`, 'main', 'dismissed', '참여작을 그대로 두기로 했어요', 'public'],
  ]],
  ['entry', 'private', '배우가 나만 보기로 바꿨어요', [
    ['숨기기', '', '이 참여작을 숨길까요?', '배우가 다시 공개해도 보이지 않아요. 여기서는 되돌릴 수 없고, 올린 배우에게는 「확인 중」으로 보여요.', 'danger', 'kept_hidden', '참여작을 숨겼어요', 'hidden_by_report'],
    ['그대로 두기', 'main', '이 참여작을 그대로 둘까요?', `${ONCE} 지금은 올린 배우만 볼 수 있고, 배우가 다시 공개하면 앱에 보여요.`, 'main', 'dismissed', '참여작을 그대로 두기로 했어요', 'private'],
  ]],
  ['entry', 'hidden_by_report', '지금 가려져 있어요', [
    ['다시 보이게 하기', '', '이 참여작을 다시 보이게 할까요?', `${ONCE} 누르면 앱에 바로 다시 보여요.`, 'main', 'dismissed', '참여작을 다시 보이게 했어요', 'public'],
    ['계속 숨기기', 'main', '이 참여작을 계속 숨길까요?', `${ONCE} 올린 배우에게는 계속 「확인 중」으로 보여요.`, 'main', 'kept_hidden', '참여작을 계속 숨기기로 했어요', 'hidden_by_report'],
  ]],
  ['entry', 'deleted', '이미 지워졌어요', [['확인했어요, 마치기', 'main', null, null, 'main', 'dismissed', '신고를 마쳤어요. 참여작은 이미 지워졌어요', 'deleted']]],
  ['comment', 'hidden', '지금 가려져 있어요', [
    ['다시 보이게 하기', '', '이 댓글을 다시 보이게 할까요?', `${ONCE} 누르면 앱에 바로 다시 보여요.`, 'main', 'dismissed', '댓글을 다시 보이게 했어요', 'visible'],
    ['계속 숨기기', 'main', '이 댓글을 계속 숨길까요?', `${ONCE} 쓴 배우에게는 계속 「확인 중」으로 보여요.`, 'main', 'kept_hidden', '댓글을 계속 숨기기로 했어요', 'hidden'],
  ]],
  ['comment', 'visible', '지금 공개돼 있어요', [['그대로 두고 마치기', 'main', '이 댓글을 그대로 두고 마칠까요?', `${ONCE} 댓글은 지금처럼 앱에 보여요.`, 'main', 'dismissed', '댓글을 그대로 두기로 했어요', 'visible']], '공개돼 있는 댓글을 숨기는 방법은 아직 없어요.'],
  ['comment', 'deleted', '이미 지워졌어요', [['확인했어요, 마치기', 'main', null, null, 'main', 'dismissed', '신고를 마쳤어요. 댓글은 이미 지워졌어요', 'deleted']]],
  ['challenge', 'visible', '지금 공개돼 있어요', [['그대로 두고 마치기', 'main', '이 챌린지를 그대로 두고 마칠까요?', `${ONCE} 챌린지는 지금처럼 앱에 보여요.`, 'main', 'dismissed', '챌린지를 그대로 두기로 했어요', 'visible']], '숨기려면 챌린지 화면에서 먼저 숨긴 뒤'],
  ['challenge', 'review', '검토하는 동안 가려져 있어요', [
    ['다시 보이게 하기', '', '이 챌린지를 다시 보이게 할까요?', `${ONCE} 누르면 앱에 바로 다시 보여요.`, 'main', 'dismissed', '챌린지를 다시 보이게 했어요', 'visible'],
    ['계속 숨기기', 'main', '이 챌린지를 계속 숨길까요?', ONCE, 'main', 'kept_hidden', '챌린지를 계속 숨기기로 했어요', 'review'],
  ]],
  ['challenge', 'hidden', '지금 가려져 있어요', [['숨긴 채로 마치기', 'main', '이 챌린지를 숨긴 채로 마칠까요?', ONCE, 'main', 'kept_hidden', '챌린지를 계속 숨기기로 했어요', 'hidden']], '다시 보이게 하려면 챌린지 화면에서'],
  ['entry', 'frozen', '지금 모습을 알 수 없어요', [], '여기서 정할 수 없어요'],
]

describe('신고를 정하는 단추는 지금 모습대로다', () => {
  it.each(CASES)('%s · %s', async (target_type, target_state, now, presses, hint) => {
    const reset = () => { rows = [1, 2].map((n) => report(id(n), { target_type, target_state })); sent = [] }
    released = target_type === 'entry' ? 'public' : 'visible'
    reset()
    await open()
    expect(words(document.querySelector('.detail-head .row'))).toContain(now)
    expect(buttons().map(({ go, ...rest }) => [...Object.values(rest), tone(go), go.getAttribute('value')])).toEqual(presses.map((each) => each.slice(0, 6)))
    const said = words(document.querySelector('.decide .banner'))
    if (hint) expect(said).toContain(hint)
    else expect(said).toBeNull()
    for (const [index, [, , , , , resolution, done, after]] of presses.entries()) {
      reset()
      expect(await press(POST, valuesOf(document.querySelector<HTMLFormElement>('.decide')!, buttons()[index].go))).toEqual([200, { done, go: '/ops/reports' }])
      expect(sent[0]).toEqual({ path: `/reports/${id(1)}`, body: { resolution, note: null, reviewer: 'ops' } })
      expect(rows.map((row) => [row.status, row.target_state]), '남은 신고 없이 마친다').toEqual([['reviewed', after], ['reviewed', after]])
    }
  })

  it('신고는 사람 수가 아니라 건수로 적는다. AI 검사가 올린 것도 섞여 있다', async () => {
    await open()
    expect(words(document.querySelector('.picks'))).toContain('스팸 같아요 · 3건')
    expect(words(document.querySelector('.facts'))).toMatch(/신고3건 \(배우인지 AI 검사인지는 알 수 없어요\)/)
    expect(document.body.textContent).not.toContain('신고한 사람')
  })

  it('마친 것에는 무엇으로 정했는지와 지금 모습을 함께 적는다', async () => {
    rows = [report(id(1), { target_id: id(101), target_type: 'entry', target_state: 'public', status: 'reviewed', resolution: 'dismissed' }), report(id(2), { target_state: 'visible', status: 'reviewed', resolution: 'kept_hidden' })]
    await open('/ops/reports?tab=done')
    expect([...document.querySelectorAll('tbody tr')].map((row) => words(row.children[2]))).toEqual(['숨기지 않기로 함지금 공개돼 있어요', '숨기기로 함지금 공개돼 있어요'])
  })
})

const values = { target_type: 'comment', target_state: 'hidden', note: '' }
it('마친 것이 많아도 방금 정한 것이 맨 위에 나온다', async () => {
  rows = Array.from({ length: 289 }, (_, n) => report(id(n + 1), { status: 'reviewed', resolution: 'dismissed', reviewed_at: '2026-12-16T00:00:00Z' }))
  Object.assign(rows.at(-1)!, { reviewed_at: '2027-01-02T00:00:00Z', resolution_note: '방금 정함' })
  await open('/ops/reports?tab=done')
  const lines = [...document.querySelectorAll('tbody tr')]
  expect(lines).toHaveLength(100)
  expect(words(lines[0])).toContain('방금 정함')
  expect(words(document.querySelector('.caption.meta'))).toContain('모두 289건 가운데 최근에 정한 100건이에요.')
})

it('다시 보이게 하려면 그 대상에 남은 신고를 모두 풀어야 한다', async () => {
  rows[1].status = 'reviewed' // 그사이 다른 사람이 정했다
  expect(await press(POST, { ...values, ids: [1, 2, 3].map(id).join(','), resolution: 'dismissed', note: ' 문제없음 ' })).toEqual([200, { done: '댓글을 다시 보이게 했어요', go: '/ops/reports' }])
  expect(sent.map((each) => each.path)).toEqual([1, 2, 3].map((n) => `/reports/${id(n)}`))
  expect(sent[0].body).toEqual({ resolution: 'dismissed', note: '문제없음', reviewer: 'ops' })
})

it('숨기기는 한 번만 보낸다. 나머지는 서버가 함께 닫는다', async () => {
  expect((await press(POST, { ...values, ids: [1, 2].map(id).join(','), resolution: 'kept_hidden' }))[0]).toBe(200)
  expect(sent).toEqual([{ path: `/reports/${id(1)}`, body: { resolution: 'kept_hidden', note: null, reviewer: 'ops' } }])
})

it.each([['hidden', '댓글은 지금 가려져 있어요'], ['deleted', '댓글은 이미 지워졌어요']])('누른 것과 다르게 되었으면(%s) 지금 모습을 알린다', async (after, said) => {
  released = after
  expect((await press(POST, { ...values, ids: rows.map((row) => row.id).join(','), resolution: 'dismissed' }))[1].done).toBe(`신고를 마쳤어요. ${said}`)
})

it('정하지 못했으면 까닭을 적고, 그 모습에 없는 판정과 다른 사이트의 요청은 서버로 보내지 않는다', async () => {
  rows[0].status = 'reviewed'
  expect(await press(POST, { ...values, ids: id(1), resolution: 'dismissed' })).toEqual([422, { error: '이미 정한 신고예요. 목록을 다시 불러와 주세요.' }])
  sent = []
  expect((await press(POST, { ...values, ids: id(1), resolution: 'restored' }))[0]).toBe(400)
  expect((await press(POST, { ...values, target_state: 'visible', ids: id(1), resolution: 'kept_hidden' }))[0]).toBe(400)
  expect((await press(POST, { ...values, ids: id(1), resolution: 'dismissed' }, 'https://evil.example.com'))[0]).toBe(403)
  expect(sent).toEqual([])
})

it('문의를 닫으면 되돌릴 값을 함께 준다', async () => {
  expect(await press(setInquiry, { id: id(7), status: 'closed' })).toEqual([200, { done: '문의를 닫았어요', undo: { id: id(7), status: 'open' }, go: '/ops/inquiries' }])
  expect(sent).toEqual([{ path: `/support/inquiries/${id(7)}`, body: { status: 'closed' } }])
})
