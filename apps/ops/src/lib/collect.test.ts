import { beforeEach, expect, it, vi } from 'vitest'
import { afterCollect } from './collect'
import { requestCollect } from './snapshot-source'

vi.mock('./snapshot-source', () => ({ requestCollect: vi.fn() }))
const open = (action: string | null, path = '/ops/system?tab=ai') => {
  const form = new FormData()
  if (action) form.set('action', action)
  return afterCollect({ url: new URL(path, 'https://ops.example.com'), locals: { form: action ? form : null } })
}
beforeEach(() => vi.mocked(requestCollect).mockReset())

it('다시 받기를 누른 요청만 수집기에 알린다', async () => {
  expect([await open(null), await open('login')]).toEqual([null, null])
  expect(requestCollect).not.toHaveBeenCalled()
})
it('고른 것을 지킨 채 알린 결과를 들고 돌아간다', async () => {
  vi.mocked(requestCollect).mockResolvedValueOnce(true).mockResolvedValueOnce(false)
  expect([await open('refresh'), await open('refresh', '/ops?requested=1')]).toEqual(['/ops/system?tab=ai&requested=1', '/ops?requested=fail'])
})
