/** 배우를 찾는 칸: 치는 동안 아래에 후보를 붙인다. 위아래 키로 고르고 엔터로 연다. 후보가 없으면 엔터는 목록으로 간다. */
import { $$, ask, make } from '../lib/client'

const face = document.querySelector<HTMLTemplateElement>('#find-face')
type Found = { actors: { code: string; name: string; note: string }[]; total: number }

for (const form of $$<HTMLFormElement>('.find')) {
  const input = form.querySelector('input')!
  const list = form.querySelector<HTMLElement>('[role=listbox]')!
  let asked = '', timer = 0, chosen = 0

  const options = () => $$<HTMLAnchorElement>('[role=option]', list)
  const close = () => { list.hidden = true; input.setAttribute('aria-expanded', 'false'); input.removeAttribute('aria-activedescendant') }
  function choose(next: number): void {
    const all = options()
    chosen = (next + all.length) % all.length
    all.forEach((option, index) => option.setAttribute('aria-selected', String(index === chosen)))
    input.setAttribute('aria-activedescendant', all[chosen].id)
  }
  function show({ actors, total }: Found, query: string): void {
    if (!actors.length) return close()
    list.replaceChildren(...actors.map(({ code, name, note }, index) => {
      const words = make('span', 'two', make('b', 'clip', name), make('small', 'clip', note))
      const option = make('a', 'pop-item', ...(face ? [face.content.cloneNode(true)] : []), words)
      return Object.assign(option, { href: `/ops/actors/${code}`, role: 'option', id: `${list.id}-${index}` })
    }), ...(total > actors.length ? [Object.assign(make('a', 'pop-item more', `맞는 배우 ${total.toLocaleString('ko-KR')}명 모두 보기`), { href: `/ops/actors?${new URLSearchParams({ q: query })}`, role: 'option', id: `${list.id}-more` })] : []))
    list.hidden = false
    input.setAttribute('aria-expanded', 'true')
    choose(0)
  }
  async function look(): Promise<void> {
    const query = input.value.trim()
    if (query === asked && !list.hidden) return
    asked = query
    if (!query) return close()
    // 못 찾아도 엔터로 목록을 열 수 있으므로 여기서는 조용히 닫는다.
    const found: Found | null = await ask(`/ops/actors.json?${new URLSearchParams({ q: query })}`, '찾지 못했어요').catch(() => null)
    if (query === input.value.trim()) found ? show(found, query) : close()
  }

  input.addEventListener('input', () => { clearTimeout(timer); timer = window.setTimeout(look, 150) })
  input.addEventListener('focus', () => { if (input.value.trim() && options().length) { list.hidden = false; input.setAttribute('aria-expanded', 'true') } })
  input.addEventListener('keydown', (event) => {
    if (list.hidden || event.isComposing) return
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') { event.preventDefault(); choose(chosen + (event.key === 'ArrowDown' ? 1 : -1)) }
    else if (event.key === 'Enter') { event.preventDefault(); options()[chosen].click() }
    else if (event.key === 'Escape') { event.preventDefault(); close() }
  })
  document.addEventListener('click', (event) => { if (!form.contains(event.target as Node)) close() })
  form.addEventListener('focusout', (event) => { if (event.relatedTarget && !form.contains(event.relatedTarget as Node)) close() })
}
