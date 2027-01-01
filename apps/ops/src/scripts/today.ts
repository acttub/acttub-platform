/** 「오늘」: 챙길 일과 방금 연습한 배우를 따로 받아 채우고, 다시 받기가 끝나면 화면을 새로 연다. */
import { make } from '../lib/client'
import { watchSnapshot } from '../lib/ops-refresh'
import { toast } from '../lib/toast'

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
document.querySelectorAll<HTMLElement>('[data-part]').forEach((box) => void fill(box))
watchSnapshot(() => {
  document.querySelector('[data-busy]')?.removeAttribute('data-busy')
  toast('자료를 모으는 서버가 답하지 않아요. 잠시 뒤에 다시 눌러 주세요.')
})
