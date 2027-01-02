import { expect, it } from 'vitest'
import { paged, withParams } from './paging'

const rows = Array.from({ length: 120 }, (_, n) => n)
it('50줄씩 자르고, 없는 쪽은 가장 가까운 쪽으로 본다', () => {
  const at = (page: string) => { const { rows: own, ...rest } = paged(rows, new URLSearchParams({ page })); return [own[0], own.length, rest.page, rest.from, rest.to] }
  expect([at(''), at('3'), at('99'), at('-1'), at('x')]).toEqual([[0, 50, 1, 1, 50], [100, 20, 3, 101, 120], [100, 20, 3, 101, 120], [0, 50, 1, 1, 50], [0, 50, 1, 1, 50]])
  expect(paged([], new URLSearchParams())).toMatchObject({ rows: [], pages: 1, total: 0 })
})
it('조건을 바꾸면 다른 조건은 두고 첫 쪽으로 간다', () => {
  const url = new URL('https://ops.example.test/ops/actors?q=한&page=3')
  expect(decodeURIComponent(withParams(url, { show: 'pro' }))).toBe('/ops/actors?q=한&show=pro')
  expect(withParams(url, { q: null })).toBe('/ops/actors')
  expect(decodeURIComponent(withParams(url, { page: 2 }))).toBe('/ops/actors?q=한&page=2')
})
