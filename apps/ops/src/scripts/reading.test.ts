// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

let audio: HTMLAudioElement, paused = true
const line = (id: string, text: string) => `<tr><td><button data-recording="${id}" data-line="${text}">0:04</button></td></tr>`
beforeEach(async () => {
  paused = true
  document.body.innerHTML = `<table>${line('a', '첫 대사')}${line('b', '둘째 대사')}</table><div class="playing" hidden><button data-toggle></button><b></b><span data-time></span><button data-next></button><p hidden></p></div>`
  vi.stubGlobal('Audio', class { constructor() {
    audio = document.createElement('audio')
    Object.defineProperty(audio, 'paused', { get: () => paused })
    const turn = (to: boolean) => { if (paused !== to) { paused = to; audio.dispatchEvent(new Event(to ? 'pause' : 'play')) } }
    return Object.assign(audio, { play: async () => turn(false), pause: () => turn(true) })
  } })
  vi.stubGlobal('fetch', vi.fn(async (url: string) => Response.json({ playback_url: `https://media.example.test/${new URL(url, 'https://x.test').searchParams.get('id')}.mp3` })))
  vi.resetModules()
  await import('./reading')
})
afterEach(() => vi.unstubAllGlobals())
const at = <E extends HTMLElement>(selector: string) => document.querySelector<E>(selector)!

it('줄을 누르면 그 녹음이 들리고, 다시 누르면 주소를 새로 받지 않고 멈춘다', async () => {
  at('[data-recording=a]').click()
  await vi.waitFor(() => expect(paused).toBe(false))
  expect([audio.src, at('.playing b').textContent, at('.playing').hidden, at('tr').className]).toEqual(['https://media.example.test/a.mp3', '첫 대사', false, 'on sound'])
  at('[data-recording=a]').click()
  expect([paused, vi.mocked(fetch).mock.calls.length, at('[data-toggle]').getAttribute('aria-label')]).toEqual([true, 1, '재생'])
})
it('다음을 누르면 다음 줄이 들리고, 마지막 줄에서는 누를 수 없다', async () => {
  at('[data-recording=a]').click()
  await vi.waitFor(() => expect(paused).toBe(false))
  at('[data-next]').click()
  await vi.waitFor(() => expect(audio.src).toBe('https://media.example.test/b.mp3'))
  expect([at('.playing b').textContent, at<HTMLButtonElement>('[data-next]').disabled]).toEqual(['둘째 대사', true])
})
it('녹음을 못 받으면 까닭을 적고, 다시 누르면 새로 받는다', async () => {
  vi.mocked(fetch).mockResolvedValueOnce(Response.json({ error: '이 녹음을 찾지 못했어요.' }, { status: 502 }))
  at('[data-recording=a]').click()
  await vi.waitFor(() => expect(at('.playing p').textContent).toBe('이 녹음을 찾지 못했어요.'))
  at('[data-toggle]').click()
  await vi.waitFor(() => expect(paused).toBe(false))
  expect(at('.playing p').hidden).toBe(true)
})
