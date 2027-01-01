/** 앱 광고와 블로그의 화면 스크립트가 함께 쓰는 것. */
import { IMAGE_ERRORS, IMAGE_TYPES, MAX_IMAGE_BYTES } from './images'

export const $ = <E extends HTMLElement = HTMLElement>(selector: string, root: ParentNode = document) => root.querySelector<E>(selector)!
export const $$ = <E extends HTMLElement = HTMLElement>(selector: string, root: ParentNode = document) => [...root.querySelectorAll<E>(selector)]
export const on = <E extends HTMLElement = HTMLElement>(selector: string, type: string, run: (element: E, event: Event) => unknown) =>
  $$<E>(selector).forEach((element) => element.addEventListener(type, (event) => run(element, event)))
/** 파일을 고를 때마다 부른다. 같은 파일을 다시 골라도 되게 칸은 비운다. */
export const onFile = (selector: string, run: (file: File) => unknown) => on<HTMLInputElement>(selector, 'change', (picker) => {
  const file = picker.files?.[0]
  picker.value = ''
  if (file) run(file)
})

export function make<Tag extends keyof HTMLElementTagNameMap>(tag: Tag, className: string, ...children: (Node | string)[]) {
  const element = document.createElement(tag)
  element.className = className
  element.append(...children)
  return element
}

/** 서버가 준 오류 글을 던진다. 서버까지 못 갔으면 `failed` 와 상태를 적는다. */
export async function ask(path: string, failed: string, init?: RequestInit) {
  const response = await fetch(path, init)
  const payload = await response.json().catch(() => null)
  if (!response.ok || !payload) throw Object.assign(new Error(payload?.error || `${failed} (${response.status})`), { status: response.status })
  return payload
}
export const post = (path: string, failed: string, body: unknown) =>
  ask(path, failed, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

export async function postImage(path: string, file: File) {
  if (!IMAGE_TYPES.includes(file.type)) throw new Error(IMAGE_ERRORS[415])
  if (file.size > MAX_IMAGE_BYTES) throw new Error(IMAGE_ERRORS[413])
  return ask(path, '올리기 실패', { method: 'POST', headers: { 'Content-Type': file.type }, body: file })
}

/** 하는 동안의 글과 끝난 뒤의 글을 `line` 에 적는다. 실패하면 까닭을 빨갛게 적는다. 하는 동안 `locked` 단추는 잠근다. */
export async function tell(line: HTMLElement, doing: string, run: () => Promise<Node | string>, ...locked: HTMLButtonElement[]) {
  const lock = (busy: boolean) => locked.forEach((button) => { button.disabled = busy })
  line.textContent = doing
  line.classList.remove('err')
  lock(true)
  try {
    line.replaceChildren(await run())
  } catch (error) {
    line.textContent = (error as Error).message
    line.classList.add('err')
  }
  lock(false)
}
