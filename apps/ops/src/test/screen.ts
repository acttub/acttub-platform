/** Astro 화면을 그려 새 브라우저 창에 넣는다. Astro 는 노드에서만 그리므로 창은 시험마다 따로 만든다. */
import { experimental_AstroContainer as AstroContainer } from 'astro/container'
// @ts-expect-error 타입 묶음이 없다. 시험에서만 쓴다.
import { JSDOM } from 'jsdom'
import { vi } from 'vitest'

const GLOBALS = ['document', 'history', 'location', 'localStorage', 'sessionStorage', 'FormData', 'Event', 'HTMLElement', 'HTMLAnchorElement', 'HTMLImageElement']
const container = await AstroContainer.create()

export function newWindow(path: string): void {
  const { window } = new JSDOM('', { url: `https://ops.example.com${path}` })
  for (const name of GLOBALS) vi.stubGlobal(name, window[name])
  vi.stubGlobal('addEventListener', window.addEventListener.bind(window))
}
/** 본문만 넣는다. 그 화면의 스크립트는 부르는 쪽에서 import 한다. */
export async function draw(Screen: Parameters<typeof container.renderToString>[0], options: Parameters<typeof container.renderToString>[1] = {}): Promise<void> {
  document.body.innerHTML = (await container.renderToString(Screen, options)).replace(/^[\s\S]*<main/, '<main').replace(/<\/main>[\s\S]*$/, '</main>')
}
export const at = <E extends HTMLElement>(selector: string) => document.querySelector<E>(selector)!
export function write(values: Record<string, string>): void {
  for (const [name, value] of Object.entries(values)) {
    const field = at<HTMLInputElement>(`[name=${name}]:not([type=hidden])`)
    field.value = value
    field.dispatchEvent(new Event('input', { bubbles: true }))
  }
}
/** 고르는 칸은 눌러야 바뀐다. */
export const choose = (name: string, value: string) => at(`[name="${name}"][value="${value}"]`).click()
/** 파일을 고른 것처럼 칸에 넣는다. 그림 한 장이다. */
export function pick(selector: string, { type = 'image/png', size = 10 } = {}): void {
  const input = at<HTMLInputElement>(selector)
  Object.defineProperty(input, 'files', { configurable: true, value: [Object.defineProperty(new File(['x'], '그림.png', { type }), 'size', { value: size })] })
  input.dispatchEvent(new Event('change', { bubbles: true }))
}
