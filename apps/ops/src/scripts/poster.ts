/** 공지 만들기: 고른 것에 따라 칸을 보이고, 적는 대로 앱에서 보일 모습을 바꾼다. */
import { $, onFile } from '../lib/client'
import { sendImage, showWhen } from '../lib/compose'

const form = $<HTMLFormElement>('#poster')
const value = (name: string) => String(new FormData(form).get(name) ?? '').trim()
const art = $<HTMLImageElement>('[data-see="art"]')
let uploaded = ''

function show(): void {
  showWhen(form)
  const picture = value('picture'), action = value('cta_action')
  const source = picture === 'acty' ? art.dataset.acty! : picture === 'upload' ? uploaded : ''
  art.hidden = !source
  if (source) art.src = source
  $('[data-see="hidden-art"]').hidden = picture !== 'upload' || !!uploaded || !value('image')
  $('[data-see="title"]').textContent = value('title') || '제목을 적으면 여기에 보여요'
  $('[data-see="body"]').textContent = value('body')
  $('[data-see="body"]').hidden = !value('body')
  const button = $('[data-see="button"]')
  button.hidden = action === 'none'
  button.textContent = value('cta_label') || '버튼'
  const target = $<HTMLInputElement>('[name="cta_target"]')
  target.placeholder = action === 'url' ? 'https://' : '/reading'
  $('#target-help').textContent = action === 'url' ? '누르면 휴대폰의 인터넷 화면에서 열려요' : '앱 화면의 주소를 적어요. / 로 시작해요'
}
form.addEventListener('input', (event) => {
  const input = event.target as HTMLInputElement
  // 둘 다 고를 수는 없다. 나중에 고른 것만 남긴다.
  if (input.name === 'locale' && input.checked) form.querySelectorAll<HTMLInputElement>('[name="locale"]').forEach((other) => { other.checked = other === input })
  const label = $<HTMLInputElement>('[name="cta_label"]')
  if (input.name === 'cta_action' && input.value === 'cloud_voice_enable' && !label.value) label.value = '고품질 목소리 켜기'
  show()
})
onFile('#poster-file', async (file) => {
  if (!(await sendImage('/ops/poster-image.json', file, $<HTMLInputElement>('[name="image"]'), $('#file-help')))) return
  uploaded = URL.createObjectURL(file)
  show()
})
show()
