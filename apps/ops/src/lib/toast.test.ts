// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { showLater, toast, toastLater } from './toast'

beforeEach(() => { vi.useFakeTimers(); document.body.innerHTML = ''; sessionStorage.clear() })
afterEach(() => vi.useRealTimers())
const box = () => document.querySelector<HTMLElement>('[data-toast]')

it('알림은 6초 뒤에 사라지고, 되돌릴 수 있으면 더 오래 둔다', () => {
  toast('닫았어요')
  vi.advanceTimersByTime(6_000)
  expect(box()!.hidden).toBe(true)
  toast('닫았어요', { label: '되돌리기', run: () => {} })
  vi.advanceTimersByTime(6_000)
  expect(box()!.hidden).toBe(false)
  vi.advanceTimersByTime(6_000)
  expect(box()!.hidden).toBe(true)
})

it('옮긴 화면에서 한 번만 알리고, 되돌리기는 앞 화면에서 한 일로 보낸다', () => {
  const back = vi.fn()
  toastLater({ text: '공지를 켰어요', path: '/ops/posters.json', undo: { id: '1', active: '' } })
  showLater(back)
  expect(box()!.textContent).toContain('공지를 켰어요')
  box()!.querySelector('button')!.click()
  expect(back).toHaveBeenCalledExactlyOnceWith('/ops/posters.json', { id: '1', active: '' })
  document.body.innerHTML = ''
  showLater(back)
  expect(box()).toBeNull()
})

it('되돌릴 수 없는 일에는 되돌리기를 두지 않는다', () => {
  toastLater({ text: '저장했어요' })
  showLater(vi.fn())
  expect([box()!.textContent, box()!.querySelector('button')]).toEqual(['저장했어요', null])
})
