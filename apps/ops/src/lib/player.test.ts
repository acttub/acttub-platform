import { afterEach, expect, it, vi } from 'vitest'
import { requestUrl } from './player'

afterEach(() => { vi.unstubAllGlobals() })

it('누를 때마다 주소를 새로 받고 브라우저에 담아 두지 않는다', async () => {
  const fetcher = vi.fn<typeof fetch>(async () => Response.json({ playback_url: 'https://media.example.test/a.mp3', expires_in: 600 }))
  vi.stubGlobal('fetch', fetcher)
  expect(await requestUrl('reading', 'rec a')).toBe('https://media.example.test/a.mp3')
  expect(fetcher).toHaveBeenCalledExactlyOnceWith('/ops/reading-playback.json?id=rec%20a', { credentials: 'same-origin', cache: 'no-store' })
})

it.each([
  ['서버가 까닭을 주면 그대로', async () => Response.json({ error: '파기된 녹음입니다.' }, { status: 502 }), '파기된 녹음입니다.'],
  ['주소가 비어 오면 정한 글로', async () => Response.json({}), '녹음을 불러오지 못했어요.'],
  ['연결이 끊기면 정한 글로', async () => { throw new TypeError('offline') }, '녹음을 불러오지 못했어요.'],
])('%s 알린다', async (_name, reply, message) => {
  vi.stubGlobal('fetch', vi.fn(reply))
  await expect(requestUrl('reading', 'rec-a', '녹음을 불러오지 못했어요.')).rejects.toThrow(message)
})
