/** 영상·녹음 재생(브라우저). 누를 때마다 10분짜리 주소를 새로 받는다. */
export async function requestUrl(kind: string, id: string, fallback = '재생 주소를 발급하지 못했습니다.'): Promise<string> {
  const response = await fetch(`/ops/${kind}-playback.json?id=${encodeURIComponent(id)}`, { credentials: 'same-origin', cache: 'no-store' }).catch(() => null)
  const payload = await response?.json().catch(() => null)
  if (!response?.ok || !payload?.playback_url) throw new Error(payload?.error ?? fallback)
  return payload.playback_url
}

/**
 * 재생 칸(`data-player`) 하나를 목록의 단추(`data-media-id`)들이 함께 쓴다. 만료되거나 실패하면 「주소 재발급」을 켠다.
 * `noun` 은 화면 글에 쓰는 말(영상·음성)이다.
 */
export function mountPlayer(kind: string, noun: string) {
  const box = document.querySelector<HTMLElement>('[data-player]')
  if (!box) return
  const part = <E extends HTMLElement = HTMLElement>(name: string) => box.querySelector<E>(`[data-${name}]`)!
  const [title, line, state, media] = [part('title'), part('line'), part('state'), part<HTMLMediaElement>('media')]
  const [play, reissue] = [part<HTMLButtonElement>('play'), part<HTMLButtonElement>('reissue')]
  let id = ''
  let expiry = 0
  let version = 0 // 다른 것을 고르면 늦게 온 앞선 결과를 버린다.

  const canReissue = (able: boolean) => {
    reissue.disabled = !able
    reissue.textContent = able ? '주소 재발급' : '발급 중'
  }
  const clear = () => {
    window.clearTimeout(expiry)
    media.pause()
    media.removeAttribute('src')
    media.load()
    play.disabled = true
    play.textContent = `${noun} 재생`
  }
  const fail = (message: string) => {
    version += 1
    clear()
    state.textContent = message
    canReissue(true)
  }
  const failToPlay = () => fail(`${noun}을 재생하지 못했습니다. 주소를 다시 발급해 주세요.`)
  const start = async () => {
    const mine = version
    play.disabled = true
    state.textContent = `${noun}을 불러오고 있습니다.`
    const error = await media.play().catch((reason: Error) => reason)
    if (mine !== version) return
    if (error && error.name !== 'NotAllowedError') return failToPlay()
    play.disabled = false
    state.textContent = error ? `${noun} 재생 버튼을 눌러 주세요.` : `${noun}을 재생하고 있습니다.`
  }
  const issue = async () => {
    const mine = ++version
    clear()
    box.hidden = false
    box.scrollIntoView({ block: 'start', behavior: 'smooth' })
    state.textContent = '재생 주소를 발급하고 있습니다.'
    canReissue(false)
    const url = await requestUrl(kind, id).catch((reason: Error) => reason)
    if (mine !== version) return
    if (url instanceof Error) return fail(url.message)
    media.src = url
    canReissue(true)
    expiry = window.setTimeout(() => fail('재생 주소가 만료되었습니다. 다시 발급해 주세요.'), 600_000)
    await start()
  }

  document.querySelectorAll<HTMLButtonElement>('[data-media-id]').forEach((button) => button.addEventListener('click', () => {
    id = button.dataset.mediaId!
    title.textContent = button.dataset.title!
    line.textContent = button.dataset.line ?? ''
    void issue()
  }))
  reissue.addEventListener('click', () => void issue())
  play.addEventListener('click', () => (media.paused ? void start() : media.pause()))
  media.addEventListener('playing', () => {
    play.disabled = false
    play.textContent = '일시 정지'
    state.textContent = `${noun}을 재생하고 있습니다.`
  })
  media.addEventListener('pause', () => { play.textContent = `${noun} 재생` })
  media.addEventListener('ended', () => {
    play.textContent = '다시 재생'
    state.textContent = '재생이 끝났습니다.'
  })
  media.addEventListener('error', () => { if (media.currentSrc) failToPlay() })
}
