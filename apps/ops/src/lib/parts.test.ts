// @vitest-environment jsdom
import { afterEach, expect, it, vi } from 'vitest'
import { fillParts } from './parts'

afterEach(() => { vi.unstubAllGlobals() })
const settle = () => new Promise((done) => setTimeout(done))

it('따로 받는 칸을 채우고, 한 칸을 못 받으면 그 칸만 다시 부를 수 있다', async () => {
  document.body.innerHTML = ['/ops/parts/a', '/ops/parts/b'].map((part) => `<section data-part="${part}"><div class="sect-head">제목</div><i class="bone"></i></section>`).join('')
  let down = true
  vi.stubGlobal('fetch', vi.fn(async (part: string) => (part.endsWith('b') && down ? new Response('x', { status: 500 }) : new Response(`<p>${part}</p>`))))
  fillParts()
  await settle()
  const [first, second] = document.querySelectorAll('section')
  expect(first.innerHTML).toBe('<p>/ops/parts/a</p>')
  expect(second.textContent).toBe('제목불러오지 못했어요다시 불러오기')
  down = false
  second.querySelector('button')!.click()
  await settle()
  expect(second.innerHTML).toBe('<p>/ops/parts/b</p>')
})
