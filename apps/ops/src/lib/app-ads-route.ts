import { z } from 'astro/zod'
import { need, putImage, readImage, readJson, refuse, route, type Done } from './admin-route'
import { ad, adApi, adFrequency, buildAdBody, buildFrequencyBody, fitsSize, imageSize, status, type AppAd } from './app-ads'
import { AD_SIZES, adName, sizeText, windowLabel } from './app-ads-view'
import { id, keyOf } from './schema'

const WRONG = '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.'
const HOME = '/ops/app-ads'
const listOf = (state: AppAd['status']) => (state === 'active' ? HOME : `${HOME}?tab=${state}`)

/** 켜기, 멈추기, 끝내기. 스위치를 끄면 칸이 빠진 채 온다. */
const turning = z.object({ id, was: status, status: status.default('paused') })
async function turn(sent: unknown): Promise<Done> {
  const { id: key, was, status: next } = need(turning, sent, WRONG)
  const row = await adApi(`/ads/${key}`, ad, { method: 'PATCH', body: { status: next } })
  return {
    done: `${adName(row)} 광고를 ${{ active: '켰어요', paused: '멈췄어요', ended: '끝냈어요' }[next]}`,
    undo: { id: key, status: was, was: next },
    ...(next === 'ended' && { go: HOME }),
  }
}
async function save(sent: Record<string, unknown>): Promise<Done> {
  const { where, ...rest } = sent // 고른 앱 화면. 「다른 화면」이면 적은 주소를 쓴다.
  const body = buildAdBody(typeof where === 'string' && where !== 'other' ? { ...rest, app_path: where } : rest)
  if (!sent.id) {
    const row = await adApi('/ads', ad, { method: 'POST', body })
    return { done: row.status === 'active' ? '광고를 켰어요' : '꺼 둔 채 저장했어요', go: listOf(row.status) }
  }
  const key = need(id, sent.id, WRONG)
  await adApi(`/ads/${key}`, ad, { method: 'PATCH', body })
  return { done: '고친 내용을 저장했어요', go: `${HOME}/${key}` }
}
async function setFrequency(sent: Record<string, unknown>): Promise<Done> {
  const change = buildFrequencyBody(sent) // 고쳐야 할 것이 있으면 서버를 부르기 전에 알린다.
  const was = await adFrequency()
  const now = await adFrequency(change)
  return { done: `한 사람에게 ${windowLabel(now.window_minutes)}에 ${now.window_cap}개까지 보여요`, undo: was }
}

/** /ops/app-ads.json — 추가, 고치기, 켜고 끄기, 얼마나 자주 보일지 바꾸기. */
export const POST = route('광고', async ({ request }) => {
  const sent = await readJson(request)
  return 'window_minutes' in sent ? setFrequency(sent) : 'kind' in sent ? save(sent) : turn(sent)
})

/**
 * /ops/app-ads-image.json?size=BANNER — 그림의 크기를 읽어 규격을 확인하고, 운영 API 가 준 주소로 서버가 대신 올린 뒤 키를 돌려준다
 * (브라우저가 저장소에 직접 올리지 않는다).
 */
export const postImage = route('광고', async ({ request, url }) => {
  const size = need(keyOf(AD_SIZES), url.searchParams.get('size'), WRONG)
  const { type, bytes } = await readImage(request)
  const { width, height } = imageSize(bytes, type) ?? refuse(422, '그림의 크기를 읽지 못했어요. 다른 파일로 올려 주세요.')
  if (!fitsSize(size, width, height)) refuse(422, `올린 그림은 ${width}×${height}이에요. ${sizeText(size)}이나 그 2~4배 크기로 올려 주세요.`)
  const { key, upload_url } = await adApi('/ad-images', z.object({ key: z.string(), upload_url: z.string() }), {
    method: 'POST', body: { size, width, height, content_type: type, size_bytes: bytes.length },
  })
  await putImage(upload_url, type, bytes)
  return { key, width, height }
})
