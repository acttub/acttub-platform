/** 영상 자리(ui/Film.astro)를 누르면 주소를 받아 재생한다. 주소는 10분이면 끝나므로 끊기면 다시 누르게 한다. */
import { $$, make } from './client'
import { requestUrl } from './player'
import { clock } from './words'

const say = (box: HTMLElement, text: string, retry: string | null) => {
  const line = make('div', 'say', make('p', '', text))
  if (retry) line.append(Object.assign(make('button', 'btn small', retry), { type: 'button' }))
  box.replaceChildren(line)
}
/** 기록과 함께 온 주소는 다시 받을 길이 화면을 새로 여는 것뿐이다. */
const isReady = (box: HTMLElement) => box.dataset.film === 'ready'
const stopped = (box: HTMLElement) => (isReady(box) ? say(box, '영상을 재생하지 못했어요. 화면을 새로 열면 다시 볼 수 있어요.', '새로 열기') : say(box, '영상이 멈췄어요. 다시 재생해 주세요.', '다시 재생'))

function lengths(): void {
  for (const video of $$<HTMLVideoElement>('[data-film=ready] video')) {
    const mark = video.parentElement!.querySelector<HTMLElement>('.length')!
    const write = () => { if (Number.isFinite(video.duration)) { mark.textContent = clock(video.duration * 1000); mark.hidden = false } }
    video.readyState ? write() : video.addEventListener('loadedmetadata', write, { once: true })
  }
}

export function watchFilms(): void {
  lengths()
  document.addEventListener('ops:partial', lengths)
  document.addEventListener('click', async (event) => {
    const box = (event.target as Element).closest('button')?.closest<HTMLElement>('[data-film]')
    if (!box) return
    const ready = box.querySelector('video')
    if (isReady(box) && !ready) return location.reload()
    try {
      const video = ready ?? document.createElement('video')
      if (!ready) {
        say(box, '영상을 불러오고 있어요', null)
        video.src = await requestUrl(box.dataset.film!, box.dataset.id!, '영상을 불러오지 못했어요')
      }
      Object.assign(video, { controls: true, autoplay: true, playsInline: true })
      video.addEventListener('error', () => stopped(box), { once: true })
      // 다른 영상을 틀면 앞의 것은 멈춘다.
      $$<HTMLVideoElement>('video').forEach((other) => other.pause())
      box.replaceChildren(video)
      if (ready) await (video.error ? Promise.reject(video.error) : video.play())
    } catch (error) {
      if (ready) return (error as Error).name === 'NotAllowedError' ? undefined : stopped(box)
      say(box, (error as Error).message, '다시 재생')
    }
  })
}
