/** 링크 만들기 서랍. 고르고 적는 대로 링크를 보이고, 복사하면 서랍을 닫고 알린다. */
import { $ } from '../lib/client'
import { toast } from '../lib/toast'
import { trackLink, wrongName } from '../lib/track-link'

const form = $<HTMLFormElement>('[data-link-maker]')
const [input, help, made, button] = [$<HTMLInputElement>('.input', form), $('.help, .wrong', form), $('output', form), $<HTMLButtonElement>('button', form)]
const [hint, empty] = [help.textContent!, made.textContent!]
const value = (name: string) => String(new FormData(form).get(name) ?? '')

function show(): void {
  const wrong = wrongName(value('name')), link = trackLink(value('where'), value('goal'), value('name'))
  help.textContent = wrong ?? hint
  help.className = wrong ? 'wrong' : 'help'
  input.setAttribute('aria-invalid', String(!!wrong))
  made.textContent = link ?? empty
  button.disabled = !link
}
form.addEventListener('input', show)
form.addEventListener('submit', async (event) => {
  event.preventDefault()
  const link = trackLink(value('where'), value('goal'), value('name'))
  if (!link) return
  try {
    await navigator.clipboard.writeText(link)
    form.closest('dialog')!.close()
    toast('링크를 복사했어요')
  } catch {
    getSelection()?.selectAllChildren(made)
    help.textContent = '복사하지 못했어요. 만든 링크를 골라 두었으니 직접 복사해 주세요'
    help.className = 'wrong'
  }
})
show()
