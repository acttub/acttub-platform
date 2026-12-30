// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { mountPlayer } from './player'

const media = HTMLMediaElement.prototype
const find = <E extends HTMLElement>(selector: string) => document.querySelector<E>(selector)!
const state = () => find('[data-state]').textContent
const address = (name: string) => Response.json({ playback_url: `https://media.example.test/${name}.mp3`, expires_in: 600 })

beforeEach(() => {
  document.body.innerHTML = `
    <button data-media-id="rec-a" data-title="1번 줄 · 니나" data-line="나는 갈매기예요."></button><button data-media-id="rec-b" data-title="B줄"></button>
    <section data-player hidden><h3 data-title></h3><p data-line></p><p data-state></p><button data-play disabled></button><button data-reissue></button><audio data-media></audio></section>`
  Element.prototype.scrollIntoView = vi.fn()
  vi.spyOn(media, 'play').mockImplementation(async function (this: HTMLMediaElement) { this.dispatchEvent(new Event('playing')) })
  vi.spyOn(media, 'pause').mockImplementation(function (this: HTMLMediaElement) { this.dispatchEvent(new Event('pause')) })
  vi.spyOn(media, 'load').mockImplementation(() => undefined)
  vi.useFakeTimers()
})
afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})
async function open(fetcher: typeof fetch, id = 'rec-a') {
  vi.stubGlobal('fetch', fetcher)
  mountPlayer('reading', '음성')
  find(`[data-media-id="${id}"]`).click()
  await vi.advanceTimersByTimeAsync(0)
}

it('고른 것의 주소를 받아 튼다', async () => {
  const fetcher = vi.fn<typeof fetch>(async () => address('a'))
  await open(fetcher)
  expect(fetcher).toHaveBeenCalledExactlyOnceWith('/ops/reading-playback.json?id=rec-a', { credentials: 'same-origin', cache: 'no-store' })
  expect(find<HTMLAudioElement>('[data-media]').src).toBe('https://media.example.test/a.mp3')
  expect([find('[data-player] [data-title]').textContent, find('[data-player] [data-line]').textContent]).toEqual(['1번 줄 · 니나', '나는 갈매기예요.'])
  expect([find('[data-player]').hidden, state(), find('[data-play]').textContent]).toEqual([false, '음성을 재생하고 있습니다.', '일시 정지'])
})

it('브라우저가 자동 재생을 막으면 단추로 틀게 한다', async () => {
  vi.mocked(media.play).mockRejectedValueOnce(new DOMException('blocked', 'NotAllowedError'))
  await open(async () => address('a'))
  expect(state()).toBe('음성 재생 버튼을 눌러 주세요.')
  find('[data-play]').click()
  await vi.advanceTimersByTimeAsync(0)
  expect(state()).toBe('음성을 재생하고 있습니다.')
})

it('10분이 지나 주소가 만료되면 재생을 막고 다시 받게 한다', async () => {
  await open(async () => address('a'))
  await vi.advanceTimersByTimeAsync(600_000)
  expect(state()).toBe('재생 주소가 만료되었습니다. 다시 발급해 주세요.')
  expect(find<HTMLButtonElement>('[data-play]').disabled).toBe(true)
  expect([find<HTMLButtonElement>('[data-reissue]').disabled, find('[data-reissue]').textContent]).toEqual([false, '주소 재발급'])
  find('[data-reissue]').click()
  await vi.advanceTimersByTimeAsync(0)
  expect(state()).toBe('음성을 재생하고 있습니다.')
})

it('서버가 말한 까닭을 그대로 알린다', async () => {
  await open(async () => Response.json({ error: '조회 대상에서 제외되었습니다.' }, { status: 502 }))
  expect(state()).toBe('조회 대상에서 제외되었습니다.')
})

it('틀지 못하는 파일이면 다시 받으라고 알린다', async () => {
  vi.mocked(media.play).mockRejectedValueOnce(new DOMException('broken', 'NotSupportedError'))
  await open(async () => address('a'))
  expect(state()).toBe('음성을 재생하지 못했습니다. 주소를 다시 발급해 주세요.')
})

it('이어서 다른 것을 고르면 먼저 보낸 요청의 늦은 결과를 버린다', async () => {
  let answerFirst = (_response: Response) => {}
  const fetcher = vi.fn<typeof fetch>().mockReturnValueOnce(new Promise((resolve) => { answerFirst = resolve })).mockResolvedValueOnce(address('b'))
  await open(fetcher)
  find('[data-media-id="rec-b"]').click()
  await vi.advanceTimersByTimeAsync(0)
  answerFirst(address('a'))
  await vi.advanceTimersByTimeAsync(0)
  expect(find<HTMLAudioElement>('[data-media]').src).toBe('https://media.example.test/b.mp3')
  expect(find('[data-player] [data-title]').textContent).toBe('B줄')
})
