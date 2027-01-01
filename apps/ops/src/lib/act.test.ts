// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { watchActs } from './act'
import { watchPartialNav } from './partial-nav'

const page = (state: string) => `<div id="list" data-partial><form method="post" data-act="/ops/x.json"><input name="id" value="1"><button name="status" value="closed">${state}</button></form></div>`
let answer: (path: string, body: any) => Response
watchActs()
watchPartialNav()
beforeEach(() => {
  document.body.innerHTML = page('닫기')
  vi.stubGlobal('fetch', vi.fn(async (input: string | URL, init?: RequestInit) => answer(String(input), init?.body && JSON.parse(String(init.body)))))
})
afterEach(() => vi.unstubAllGlobals())
const button = (selector: string) => document.querySelector<HTMLButtonElement>(selector)!

it('누르면 값을 보내고 그 칸만 새로 그린다. 되돌리기는 받은 값을 다시 보낸다', async () => {
  const sent: unknown[] = []
  answer = (path, body) => {
    if (!path.endsWith('.json')) return new Response(page(sent.length === 1 ? '닫았음' : '다시 열림'))
    sent.push(body)
    return Response.json(sent.length === 1 ? { done: '닫았어요', undo: { id: '1', status: 'open' } } : { done: '다시 열었어요' })
  }
  button('form button').click()
  await vi.waitFor(() => expect(document.querySelector('.toast')?.textContent).toContain('닫았어요'))
  expect(button('form button').textContent).toBe('닫았음')
  button('.toast button').click()
  await vi.waitFor(() => expect(button('form button').textContent).toBe('다시 열림'))
  expect(sent).toEqual([{ id: '1', status: 'closed' }, { id: '1', status: 'open' }])
})

it('실패하면 까닭을 그 자리에 적고 단추를 도로 누를 수 있다', async () => {
  answer = () => Response.json({ error: '이미 닫은 문의예요.' }, { status: 422 })
  button('form button').click()
  await vi.waitFor(() => expect(document.querySelector('[role=alert]')?.textContent).toBe('이미 닫은 문의예요.'))
  expect(button('form button').disabled).toBe(false)
})
