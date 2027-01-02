/** 광고 추가와 고치기: 그림을 올리면 그 크기의 화면을 고를 수 있게 하고, 앱에서 보일 모습을 바꾼다. */
import { AD_SIZES, sizeText, type AdSize } from '../lib/app-ads-view'
import { $, $$, postImage } from '../lib/client'
import { showWhen } from '../lib/compose'

const form = $<HTMLFormElement>('#ad')
const value = (name: string) => String(new FormData(form).get(name) ?? '').trim()
const boxes = new Map($$('[data-size]:not(input)', form).map((box) => [box.dataset.size as AdSize, box]))
const key = (size: AdSize) => $<HTMLInputElement>('input[type=hidden]', boxes.get(size))
const screens = $$<HTMLInputElement>('[name="slots[]"]', form)

function show(): void {
  showWhen(form)
  const direct = value('kind') === 'direct'
  for (const screen of screens) {
    // 직접 받은 광고는 그 크기의 그림이 있어야 나간다. 우리 앱 광고는 그림이 없으면 글로 보인다.
    screen.disabled = direct && !key(screen.dataset.size as AdSize).value
    if (screen.disabled) screen.checked = false
  }
  $('#art-help').textContent = direct ? '올린 크기에 맞는 화면만 아래에서 고를 수 있어요' : '그림이 없는 크기의 화면에는 아래에 적은 글이 보여요'
  for (const button of $$<HTMLButtonElement>('[data-main]', form)) button.disabled = !!form.querySelector('.refused')

  const first = screens.find((screen) => screen.checked)
  const size = (first?.dataset.size ?? [...boxes.keys()].find((each) => key(each).value) ?? 'LARGE_BANNER') as AdSize
  const picture = $<HTMLImageElement>('img', boxes.get(size)), art = $<HTMLImageElement>('[data-see="art"]')
  $('[data-see="where"]').textContent = first ? ` · ${first.dataset.name}` : ''
  $('[data-see="box"]').style.aspectRatio = `${AD_SIZES[size].width} / ${AD_SIZES[size].height}`
  art.hidden = !key(size).value
  if (!art.hidden) art.src = picture.src
  $('[data-see="title"]').textContent = !art.hidden ? '' : (!direct && value('headline')) || `${sizeText(size)} 그림이 여기에 보여요`
  $('[data-see="body"]').textContent = art.hidden && !direct && size !== 'BANNER' ? value('body') : ''
}
form.addEventListener('input', show)

for (const [size, box] of boxes) {
  const picture = $<HTMLImageElement>('img', box), wrong = $('.wrong', box), words = $('em', box), clear = $('[data-clear]', box), picker = $<HTMLInputElement>('[type=file]', box)
  const refuse = (message: string) => {
    box.classList.toggle('refused', !!message)
    wrong.hidden = !message
    $('span', wrong).textContent = message
    words.textContent = message ? '다른 그림 올리기' : '그림 올리기'
  }
  picker.addEventListener('change', async () => {
    const file = picker.files?.[0]
    picker.value = '' // 같은 파일을 다시 골라도 되게 비운다.
    if (!file) return
    refuse('')
    words.textContent = '올리고 있어요…'
    try {
      key(size).value = (await postImage(`/ops/app-ads-image.json?size=${size}`, file)).key
      picture.src = URL.createObjectURL(file)
      picture.hidden = clear.hidden = false
      refuse('')
    } catch (error) {
      refuse((error as Error).message)
    }
    show()
  })
  clear.addEventListener('click', () => {
    key(size).value = ''
    picture.hidden = clear.hidden = true
    refuse('')
    show()
  })
}
show()
