/**
 * 화면의 단추가 일을 하는 길 하나. `<form data-act="주소">` 를 보내면 칸의 값을 JSON 으로 보내고, 답대로 그 칸만 새로 그리고
 * 아래에 알린다. 답의 모양은 서버 쪽 admin-route.ts 의 `Done` 이다. 실패하면 까닭을 그 자리에 적고 아무것도 바꾸지 않는다.
 */
import { $$, make, post } from './client'
import type { Done } from './admin-route'
import { toast, toastLater } from './toast'

const FAILED = '하지 못했어요'

/** 칸(id 가 있는 data-partial) 하나를 지금 서버의 모습으로 바꾼다. 못 받으면 화면을 새로 연다. */
export async function redraw(box: HTMLElement, href = location.href): Promise<void> {
  const url = new URL(href, location.href)
  const html = await fetch(url, { cache: 'no-store' }).then((response) => (response.ok ? response.text() : '')).catch(() => '')
  const fresh = html && new DOMParser().parseFromString(html, 'text/html').getElementById(box.id)
  if (!fresh) return location.assign(url)
  box.replaceWith(document.adoptNode(fresh))
  fresh.dataset.renderedSearch = url.search
  if (url.href !== location.href) history.replaceState(null, '', url)
  document.dispatchEvent(new Event('ops:partial'))
}

async function send(path: string, body: unknown, box: HTMLElement | null): Promise<void> {
  const done: Done = await post(path, FAILED, body)
  // 칸을 새로 그리면 그 안의 창도 함께 닫힌다.
  if (box) await redraw(document.getElementById(box.id) ?? box, done.go)
  else {
    toastLater({ text: done.done, path, undo: done.undo })
    return location.assign(done.go ?? location.href)
  }
  document.dispatchEvent(new Event('ops:acted'))
  toast(done.done, done.undo && {
    label: '되돌리기',
    run: () => send(path, done.undo, box).catch((error: Error) => toast(error.message)),
  })
}

/** 다른 화면에서 한 일을 이 화면에서 되돌린다. */
export async function goBack(path: string, undo: Record<string, unknown>): Promise<void> {
  try {
    const { done }: Done = await post(path, FAILED, undo)
    toastLater({ text: done })
    location.reload()
  } catch (error) { toast((error as Error).message) }
}

export function complain(form: HTMLElement, message: string): void {
  form.querySelector('[data-error]')?.remove()
  const line = make('p', 'wrong', message)
  line.dataset.error = ''
  line.role = 'alert'
  ;(form.querySelector('dialog[open] .buttons') ?? form.querySelector('[data-error-before]') ?? form.lastElementChild)?.before(line)
}

/** 같은 이름의 칸이 여럿이면(고르는 칸) 배열로 담는다. 이름 끝에 [] 를 붙인 것은 하나여도 배열이다. */
export function valuesOf(form: HTMLFormElement, submitter?: HTMLElement | null): Record<string, unknown> {
  const values: Record<string, unknown> = {}
  for (const [name, value] of new FormData(form, submitter)) {
    if (name.endsWith('[]')) (values[name.slice(0, -2)] ??= [] as unknown[]) && (values[name.slice(0, -2)] as unknown[]).push(value)
    else values[name] = value
  }
  return values
}

export function watchActs(): void {
  document.addEventListener('submit', async (event) => {
    const form = event.target as HTMLFormElement
    if (!form.dataset.act || event.defaultPrevented) return
    event.preventDefault()
    const body = valuesOf(form, event.submitter) // 잠그기 전에 읽는다. 잠근 칸은 양식에서 빠진다.
    const buttons = $$<HTMLButtonElement | HTMLInputElement>('button, input.switch', form).filter((button) => !button.disabled)
    form.querySelector('[data-error]')?.remove()
    buttons.forEach((button) => { button.disabled = true })
    try {
      await send(form.dataset.act, body, form.closest<HTMLElement>('[data-partial]'))
    } catch (error) {
      // 켜고 끄기는 적을 자리가 없어 아래에 알리고, 켜진 모습을 되돌린다.
      const flipped = form.querySelector<HTMLInputElement>('input.switch')
      if (flipped) { flipped.checked = !flipped.checked; toast((error as Error).message) } else complain(form, (error as Error).message)
    } finally {
      buttons.forEach((button) => { button.disabled = false })
    }
  })
  document.addEventListener('change', (event) => {
    const input = event.target as HTMLInputElement
    if (input.matches('[data-act] input.switch')) input.form!.requestSubmit()
  })
  // 창 열고 닫기: data-open="창 id", data-close. 바깥을 누르면 닫힌다.
  document.addEventListener('click', (event) => {
    const target = event.target as HTMLElement
    const opener = target.closest<HTMLElement>('[data-open]')
    if (opener) document.querySelector<HTMLDialogElement>(`#${opener.dataset.open}`)?.showModal()
    else if (target.closest('[data-close]') || target.matches('dialog[open]')) target.closest('dialog')?.close()
  })
}
