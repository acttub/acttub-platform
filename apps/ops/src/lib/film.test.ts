// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { watchFilms } from './film'

const play = vi.fn(async () => {}), pause = vi.fn()
Object.assign(HTMLMediaElement.prototype, { play, pause })
watchFilms()
let answer: () => Response
beforeEach(() => {
  vi.clearAllMocks()
  document.body.innerHTML = '<div data-film="challenge-video" data-id="a1"><button>재생</button></div>'
  vi.stubGlobal('fetch', vi.fn(async () => answer()))
})
afterEach(() => vi.unstubAllGlobals())
const box = () => document.querySelector<HTMLElement>('[data-film]')!
const press = () => box().querySelector('button')!.click()

it('누르면 그때 주소를 받아 그 자리에서 재생한다', async () => {
  answer = () => Response.json({ playback_url: 'https://media.example.test/v.mp4' })
  press()
  expect(box().textContent).toBe('영상을 불러오고 있어요')
  await vi.waitFor(() => expect(box().querySelector('video')?.src).toBe('https://media.example.test/v.mp4'))
  expect(vi.mocked(fetch).mock.calls[0][0]).toBe('/ops/challenge-video-playback.json?id=a1')
})
it('주소를 못 받으면 까닭을 적고, 다시 누르면 새로 받는다', async () => {
  answer = () => Response.json({ error: '이 영상을 찾지 못했어요.' }, { status: 502 })
  press()
  await vi.waitFor(() => expect(box().textContent).toBe('이 영상을 찾지 못했어요.다시 재생'))
  answer = () => Response.json({ playback_url: 'https://media.example.test/v.mp4' })
  press()
  await vi.waitFor(() => expect(box().querySelector('video')).not.toBeNull())
})
it('재생하다 주소가 끝나면 다시 재생하게 한다', async () => {
  answer = () => Response.json({ playback_url: 'https://media.example.test/v.mp4' })
  press()
  await vi.waitFor(() => expect(box().querySelector('video')).not.toBeNull())
  box().querySelector('video')!.dispatchEvent(new Event('error'))
  expect(box().textContent).toBe('영상이 멈췄어요. 다시 재생해 주세요.다시 재생')
})
it('기록과 함께 온 영상은 주소를 새로 받지 않고 바로 재생하고, 다른 영상은 멈춘다', async () => {
  document.body.innerHTML = '<video id="other"></video><div data-film="ready"><video src="https://media.example.test/c.mp4"></video><button>재생<span class="length" hidden></span></button></div>'
  press()
  await vi.waitFor(() => expect(play).toHaveBeenCalledOnce())
  expect([vi.mocked(fetch).mock.calls.length, pause.mock.contexts.map((video) => (video as HTMLElement).id), box().querySelector('video')!.controls]).toEqual([0, ['other', ''], true])
})
