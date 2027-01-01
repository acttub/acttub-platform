/** 아래에 잠깐 뜨는 알림. 되돌릴 수 있는 일은 「되돌리기」를 함께 보인다. */
import sprite from '../styles/icons.svg?url'
import { make } from './client'

const SHOWN_MS = 6_000
let timer: ReturnType<typeof setTimeout> | undefined

export function toast(text: string, action?: { label: string; run: () => unknown }): void {
  const box = document.querySelector<HTMLElement>('[data-toast]') ?? document.body.appendChild(Object.assign(make('div', 'toast'), { role: 'status' }))
  box.dataset.toast = ''
  const mark = make('span', 'mark')
  mark.innerHTML = `<svg width="20" height="20" fill="currentColor" aria-hidden="true"><use href="${sprite}#check-circle"></use></svg>`
  box.replaceChildren(mark, make('span', 'words', text))
  if (action) {
    const button = make('button', '', action.label)
    button.type = 'button'
    button.addEventListener('click', () => { hideToast(); void action.run() })
    box.append(button)
  }
  box.hidden = false
  clearTimeout(timer)
  // 되돌릴 시간을 더 준다.
  timer = setTimeout(hideToast, action ? SHOWN_MS * 2 : SHOWN_MS)
}
export function hideToast(): void {
  clearTimeout(timer)
  const box = document.querySelector<HTMLElement>('[data-toast]')
  if (box) box.hidden = true
}

/** 화면을 다시 연 뒤에 보일 알림. 줄이 목록에서 빠지는 일은 화면을 새로 받은 뒤 알린다. */
const LATER = 'ops-toast'
export const toastLater = (text: string): void => { try { sessionStorage.setItem(LATER, text) } catch {} }
export function showLater(): void {
  try {
    const text = sessionStorage.getItem(LATER)
    sessionStorage.removeItem(LATER)
    if (text) toast(text)
  } catch {}
}
