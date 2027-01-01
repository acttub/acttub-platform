import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { toCases, type Report } from './reports'
import { readTodos } from './todos'

const NOW = Date.parse('2026-12-25T14:20:00+09:00')
const at = (hours: number) => new Date(NOW + hours * 3_600_000).toISOString()
const id = (n: number) => `${String(n).padStart(8, '0')}-0000-4000-8000-000000000000`
const report = (n: number, hoursAgo: number, more: Partial<Report> = {}): Report => ({
  id: id(n), target_type: 'entry', target_id: id(100), reason: 'copyright', note: null, status: 'received', resolution: null, reviewed_by: null, reviewed_at: null, resolution_note: null, target_version: 1, current_version: 1,
  reported_text: '글', current_text: '글', target_state: 'hidden_by_report', open_reports: 1, created_at: at(-hoursAgo), first_check_due: at(24 - hoursAgo), resolve_due: at(72 - hoursAgo), ...more,
})
const fresh = { generated_at: at(-0.1), sections: { core: { ok: true, error: null, data: { as_of: at(-10), source: 'backup', excluded_actors: [] } } } }

let answers: Record<string, unknown>
let stored: () => Response
beforeEach(() => {
  vi.useFakeTimers({ now: NOW, toFake: ['Date'] })
  vi.stubEnv('ACTTUB_API_BASE', 'https://api.example.test')
  vi.stubEnv('ACTTUB_ADMIN_TOKEN', 'token')
  stored = () => new Response(JSON.stringify(fresh))
  answers = {
    '/reports': { reports: [report(1, 19), report(2, 4, { target_type: 'comment', target_id: id(101), target_state: 'visible' })], next_cursor: null },
    '/support/inquiries': { inquiries: [{ id: id(3), category: 'billing', email: 'a@example.com', body: '글', status: 'open', created_at: at(-26) }] },
    '/subscribers': { generated_at: at(0), subscriptions: [], grants: [] },
  }
  vi.stubGlobal('fetch', vi.fn(async (input: string | URL) => {
    const url = new URL(input)
    if (url.hostname === 'api.github.com') return stored()
    const answer = answers[url.pathname.replace('/v2/admin', '')]
    return answer ? Response.json(answer) : new Response('{}', { status: 500 })
  }))
})
afterEach(() => { vi.useRealTimers(); vi.unstubAllEnvs(); vi.unstubAllGlobals() })

describe('챙길 일', () => {
  it('신고는 대상마다 하나로 세고 남은 시간을 적는다', async () => {
    const { todos } = await readTodos(NOW)
    expect(todos.find((todo) => todo.href === '/ops/reports')).toMatchObject({ title: '신고 2건이 판정을 기다려요', detail: '참여작 1, 댓글 1 · 참여작은 지금 가려져 있어요', when: '5시간 안에', urgent: true })
    expect(todos.find((todo) => todo.href === '/ops/inquiries')).toMatchObject({ title: '답하지 않은 문의 1건', detail: '결제 1 · 가장 오래된 것은 어제 12:20', when: '하루 지남' })
  })

  it('공개돼 있는 것이 섞이면 모두 가려졌다고 하지 않고 몇 건인지 적는다', async () => {
    const detail = async (...reports: Report[]) => {
      answers['/reports'] = { reports, next_cursor: null }
      return (await readTodos(NOW)).todos.find((todo) => todo.href === '/ops/reports')?.detail
    }
    const open = report(2, 4, { target_id: id(102), target_state: 'public' })
    expect(await detail(report(1, 19), open)).toBe('참여작 2 · 1건은 지금 가려져 있어요')
    expect(await detail(open)).toBe('참여작 1')
  })

  it('한 곳이 실패해도 나머지는 보이고, 실패한 곳은 모두 마쳤다고 하지 않는다', async () => {
    delete answers['/support/inquiries']
    const { todos, failed } = await readTodos(NOW)
    expect(todos.map((todo) => todo.href)).toContain('/ops/reports')
    expect(failed.map((todo) => todo.title)).toContain('문의 쪽 일을 불러오지 못했어요')
  })

  it('모아 둔 자료를 못 읽으면 자료 일은 그 한 줄뿐이다', async () => {
    vi.setSystemTime(NOW + 3_600_000) // 앞 시험이 읽어 둔 자료를 다시 쓰지 않게 한다
    stored = () => new Response('{}', { status: 500 })
    const { todos } = await readTodos(NOW)
    expect(todos.filter((todo) => todo.href === '/ops/system').map((todo) => [todo.title, todo.detail])).toEqual([['모아 둔 자료를 읽지 못했어요', '유입 화면의 광고 숫자와 우리 글 숫자가 비어 있어요']])
  })
})

describe('신고 묶기', () => {
  it('같은 대상의 신고를 한 줄로, 먼저 온 것의 기한으로 묶는다', () => {
    const [only, ...rest] = toCases([report(2, 3), report(1, 19)], NOW)
    expect(rest).toEqual([])
    expect([only.first.id, only.count, only.reports.length, only.due]).toEqual([id(1), 2, 2, { ms: 5 * 3_600_000, checked: false }])
  })

  it('하루가 지나면 정할 기한을 센다. 사흘이 지나면 늦은 만큼이다', () => {
    expect(toCases([report(1, 30)], NOW)[0].due).toEqual({ ms: 42 * 3_600_000, checked: true })
    expect(toCases([report(1, 80)], NOW)[0].due.ms).toBe(-8 * 3_600_000)
  })
})

