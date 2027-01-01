/** 영상 자리(ui/Film.astro)를 누르면 주소를 받아 재생한다. 주소는 10분이면 끝나므로 끊기면 다시 누르게 한다. */
import { make } from './client'
import { requestUrl } from './player'

const say = (box: HTMLElement, text: string, retry: boolean) => {
  const line = make('div', 'say', make('p', '', text))
  if (retry) line.append(Object.assign(make('button', 'btn small', '다시 재생'), { type: 'button' }))
  box.replaceChildren(line)
}

export function watchFilms(): void {
  document.addEventListener('click', async (event) => {
    const box = (event.target as Element).closest('button')?.closest<HTMLElement>('[data-film]')
    if (!box) return
    say(box, '영상을 불러오고 있어요', false)
    try {
      const video = document.createElement('video')
      Object.assign(video, { controls: true, autoplay: true, playsInline: true, src: await requestUrl(box.dataset.film!, box.dataset.id!, '영상을 불러오지 못했어요') })
      video.addEventListener('error', () => say(box, '영상이 멈췄어요. 다시 재생해 주세요.', true), { once: true })
      // 다른 영상을 틀면 앞의 것은 멈춘다.
      document.querySelectorAll('video').forEach((other) => other.pause())
      box.replaceChildren(video)
    } catch (error) {
      say(box, (error as Error).message, true)
    }
  })
}
