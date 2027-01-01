/** 틀이 브라우저에서 하는 일. */
import { $$ } from './client'

const read = (key: string) => { try { return sessionStorage.getItem(key) } catch { return null } }
const write = (key: string, value: string) => { try { sessionStorage.setItem(key, value) } catch {} }

/** 고른 기간(?p=)은 메뉴로 다른 화면에 가도 그대로다. 기간이 있는 화면이 적어 두고, 메뉴 링크가 이어받는다. */
export function carryPeriod(): void {
  const here = document.querySelector('[data-period]')
  if (here) write('ops-period', new URL(location.href).searchParams.get('p') ?? '')
  const period = read('ops-period')
  if (period) $$<HTMLAnchorElement>('[data-period-link]').forEach((link) => { link.search = String(new URLSearchParams({ p: period })) })
}

/** 떠 있는 칸은 바깥을 누르거나 Esc 를 누르면 닫힌다. */
export function closePicks(): void {
  const close = (except?: Node | null) => $$<HTMLDetailsElement>('details.pick[open]').forEach((pick) => { if (!except || !pick.contains(except)) pick.open = false })
  document.addEventListener('click', (event) => close(event.target as Node))
  document.addEventListener('keydown', (event) => { if (event.key === 'Escape') close() })
}

/** 좁은 화면에서 탭이 넘치면 지금 탭이 보이게 밀어 둔다. */
export const showTab = (): void => $$('.tabs [aria-current]').forEach((tab) => {
  const tabs = tab.parentElement!
  tabs.scrollLeft = tab.offsetLeft - tabs.offsetLeft - (tabs.clientWidth - tab.offsetWidth) / 2
})

const paint = (counts: Record<string, number | null>) => $$('[data-count]').forEach((badge) => {
  const count = counts[badge.dataset.count!]
  badge.hidden = !count
  badge.textContent = count ? String(count) : ''
})

/** 메뉴의 신고·문의 수. 지난 화면에서 본 수를 먼저 적고 새로 물은 수로 바꾼다. 못 물으면 적지 않는다. */
export async function showCounts(): Promise<void> {
  if (!document.querySelector('[data-count]')) return
  paint(JSON.parse(read('ops-counts') ?? '{}'))
  const counts = await fetch('/ops/counts.json', { cache: 'no-store', signal: AbortSignal.timeout(10_000) })
    .then((response) => (response.ok ? response.json() : {})).catch(() => ({}))
  paint(counts)
  write('ops-counts', JSON.stringify(counts))
}
