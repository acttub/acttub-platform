/** 리딩 녹음 듣기: 줄의 단추를 누르면 아래 재생 줄에서 들린다. 다시 누르면 멈춘다. */
import { $$ } from '../lib/client'
import { requestUrl } from '../lib/player'
import { clock } from '../lib/words'

const bar = document.querySelector<HTMLElement>('.playing')
const buttons = $$<HTMLButtonElement>('[data-recording]')
if (bar && buttons.length) {
  const part = <E extends HTMLElement = HTMLElement>(name: string) => bar.querySelector<E>(name)!
  const [toggle, line, time, next, wrong] = [part('[data-toggle]'), part('b'), part('[data-time]'), part<HTMLButtonElement>('[data-next]'), part('p')]
  const audio = new Audio()
  let on = -1

  const fail = (message: string) => { wrong.textContent = message; wrong.hidden = false }
  async function listen(index: number) {
    const button = buttons[index]
    if (on === index && audio.src) return void (audio.paused ? audio.play().catch(() => fail('녹음을 재생하지 못했어요. 다시 눌러 주세요.')) : audio.pause())
    audio.pause()
    audio.removeAttribute('src')
    on = index
    bar!.classList.remove('sound')
    buttons.forEach((each) => { const { classList } = each.closest('tr')!; classList.toggle('on', each === button); classList.remove('sound') })
    bar!.hidden = false
    wrong.hidden = true
    line.textContent = button.dataset.line!
    time.textContent = `0:00 / ${button.textContent!.trim()}`
    next.disabled = index === buttons.length - 1
    try {
      const url = await requestUrl('reading', button.dataset.recording!, '녹음을 불러오지 못했어요.')
      if (on !== index) return
      audio.src = url
      await audio.play()
    } catch (error) {
      if (on !== index || (error as Error).name === 'AbortError') return
      // 주소는 10분이면 끝나므로 다음에 누르면 새로 받는다.
      audio.removeAttribute('src')
      fail(error instanceof DOMException ? '녹음을 재생하지 못했어요. 다시 눌러 주세요.' : (error as Error).message)
    }
  }
  const paint = () => {
    for (const box of [bar, buttons[on].closest('tr')!]) box.classList.toggle('sound', !audio.paused)
    toggle.setAttribute('aria-label', audio.paused ? '재생' : '멈춤')
  }
  buttons.forEach((button, index) => button.addEventListener('click', () => listen(index)))
  toggle.addEventListener('click', () => listen(on))
  next.addEventListener('click', () => listen(on + 1))
  audio.addEventListener('play', paint)
  audio.addEventListener('pause', paint)
  audio.addEventListener('timeupdate', () => { time.textContent = `${clock(audio.currentTime * 1000)} / ${buttons[on].textContent!.trim()}` })
  audio.addEventListener('error', () => { if (audio.getAttribute('src')) { audio.removeAttribute('src'); fail('녹음이 멈췄어요. 다시 눌러 주세요.') } })
}
