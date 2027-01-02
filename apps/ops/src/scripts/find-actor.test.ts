// @vitest-environment jsdom
import { beforeAll, beforeEach, expect, it, vi } from 'vitest'

const input = () => document.querySelector('input')!
const list = () => document.querySelector<HTMLElement>('[role=listbox]')!
const words = () => [...list().querySelectorAll('[role=option]')].map((option) => option.textContent)
const press = (key: string) => input().dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }))
const type = (value: string) => { input().value = value; input().dispatchEvent(new Event('input')) }
let reply: () => Response | Promise<Response>

beforeAll(async () => {
  document.body.innerHTML = '<form class="find"><input name="q"><div id="found" role="listbox" hidden></div></form>'
  vi.stubGlobal('fetch', vi.fn(async () => reply()))
  await import('./find-actor')
})
beforeEach(() => vi.mocked(fetch).mockClear())
const found = (total = 2) => () => Response.json({ actors: [{ code: 'aaaaaaaa', name: '보기 하나', note: 'Pro' }, { code: 'bbbbbbbb', name: '보기 둘', note: '자문단' }], total })

it('치기를 멈추면 한 번만 묻고, 위아래 키로 골라 엔터로 연다', async () => {
  reply = found()
  type('보')
  type('보기')
  await vi.waitFor(() => expect(words()).toEqual(['보기 하나Pro', '보기 둘자문단']))
  expect(fetch).toHaveBeenCalledTimes(1)
  const opened: string[] = []
  list().addEventListener('click', (event) => { event.preventDefault(); opened.push((event.target as Element).closest('a')!.getAttribute('href')!) })
  press('ArrowDown')
  expect(input().getAttribute('aria-activedescendant')).toBe('found-1')
  press('Enter')
  press('ArrowDown')
  press('Enter')
  expect(opened).toEqual(['/ops/actors/bbbbbbbb', '/ops/actors/aaaaaaaa'])
})

it('더 있으면 모두 보는 줄을 붙이고, Esc로 닫는다', async () => {
  reply = found(1_200)
  type('배우')
  await vi.waitFor(() => expect(words().at(-1)).toBe('맞는 배우 1,200명 모두 보기'))
  expect(list().lastElementChild!.getAttribute('href')).toBe(`/ops/actors?q=${encodeURIComponent('배우')}`)
  press('Escape')
  expect([list().hidden, input().getAttribute('aria-expanded')]).toEqual([true, 'false'])
})

it('찾지 못하거나 지우면 닫고, 늦게 온 앞의 답은 버린다', async () => {
  let late!: (response: Response) => void
  reply = () => new Promise((resolve) => { late = resolve })
  type('늦은')
  await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(1))
  reply = () => Response.json({ error: '고장' }, { status: 502 })
  type('없는')
  await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(2))
  late(found()())
  await new Promise((resolve) => setTimeout(resolve, 20))
  expect(list().hidden).toBe(true)
})
