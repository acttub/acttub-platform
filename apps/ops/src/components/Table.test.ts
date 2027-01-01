import { experimental_AstroContainer as AstroContainer } from 'astro/container'
import { expect, it } from 'vitest'
import Table from './Table.astro'

const container = await AstroContainer.create()
/** 표 몸통의 줄마다 그려진 글. 스타일을 가두는 표시(data-astro-…)는 뺀다. */
const rowsOf = async (props: Record<string, unknown>) => {
  const html = (await container.renderToString(Table, { props })).replace(/ data-astro-[^ >]+/g, '')
  return html.match(/<tr>.*?<\/tr>/gs)!.slice(1)
}

it('값이 빈 칸도 자리를 지키고, 빈 목록을 돌려준 칸만 그리지 않는다', async () => {
  const rows = [{ name: null, count: null, wide: true }, { name: '가', count: 0, wide: false }]
  const columns = [
    ['이름', (row: (typeof rows)[number]) => row.name],
    ['#수', (row: (typeof rows)[number]) => row.count],
    ['합친 칸', (row: (typeof rows)[number]) => (row.wide ? [] : 'x')],
  ]
  expect(await rowsOf({ rows, columns })).toEqual(['<tr><td></td><td class="num"></td></tr>', '<tr><td>가</td><td class="num">0</td><td>x</td></tr>'])
})

it('흐린 곁글은 글이 있을 때만 붙인다', async () => {
  const columns = [['#완료', (done: number) => done, (done: number) => done > 0 && '50%']]
  expect(await rowsOf({ rows: [1, 0], columns })).toEqual(['<tr><td class="num">1<span class="muted"> 50%</span></td></tr>', '<tr><td class="num">0</td></tr>'])
})
