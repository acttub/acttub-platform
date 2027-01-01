/** 연 뒤에 따로 받는 칸(`data-part="/ops/parts/…"`)을 채운다. 못 받으면 그 칸만 다시 불러올 수 있다. */
import { make } from './client'

async function fill(box: HTMLElement): Promise<void> {
  try {
    const response = await fetch(box.dataset.part!, { cache: 'no-store', signal: AbortSignal.timeout(20_000) })
    if (!response.ok) throw new Error(String(response.status))
    box.innerHTML = await response.text()
  } catch {
    const retry = make('button', 'btn small', '다시 불러오기')
    retry.type = 'button'
    retry.addEventListener('click', () => { retry.disabled = true; void fill(box) })
    box.replaceChildren(box.querySelector('.sect-head')!, make('div', 'error', make('span', ''), make('span', '', '불러오지 못했어요'), retry))
  }
}
export const fillParts = (): void => document.querySelectorAll<HTMLElement>('[data-part]').forEach((box) => void fill(box))
