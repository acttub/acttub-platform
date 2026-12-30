import { z } from 'astro/zod'
import { AdminApiError } from './admin-api'
import { need, readImage, readJson, refuse, route } from './admin-route'
import { ad, adApi, adFrequency, buildAdBody, buildFrequencyBody, fitsSize, imageSize, period, readStats, status } from './app-ads'
import { AD_SIZES } from './app-ads-view'
import { addDays, kstDate } from './days'
import { id, keyOf } from './schema'

const UNKNOWN = '알 수 없는 요청입니다.'
const adId = (value: unknown) => need(id, value, '올바르지 않은 광고입니다.')

/** /ops/app-ads.json?action=stats — 광고 하나의 날짜별 노출·클릭. 기간을 비우면 오늘까지 30일이다. */
export const GET = route('광고', ({ url: { searchParams } }) => {
  if (searchParams.get('action') !== 'stats') refuse(400, UNKNOWN)
  const ad = adId(searchParams.get('id'))
  const to = searchParams.get('to') || kstDate(Date.now())!
  const from = searchParams.get('from') || addDays(to, -29)
  return readStats(ad, need(period, { from, to }, '기간을 확인해 주세요.'))
})

/** /ops/app-ads.json — 등록, 수정, 상태 바꾸기, 빈도 상한 바꾸기. */
export const POST = route('광고', async ({ request }) => {
  const input = await readJson(request)
  const save = async (method: string, path: string, body: unknown) => ({ ad: await adApi(path, ad, { method, body }) })
  switch (input.action) {
    case 'create': return save('POST', '/ads', buildAdBody(input.ad))
    case 'update': return save('PATCH', `/ads/${adId(input.id)}`, buildAdBody(input.ad))
    case 'status': return save('PATCH', `/ads/${adId(input.id)}`, { status: need(status, input.status, '상태는 켜기·멈춤·종료 중 하나입니다.') })
    case 'settings':
      try {
        return { settings: await adFrequency(buildFrequencyBody(input.settings)) }
      } catch (error) {
        // 운영 API 에 이 경로가 아직 없으면 오류가 아니라 기다리라고 알린다.
        if (error instanceof AdminApiError && error.status === 404) return { settings: null, pending: true, message: error.message }
        throw error
      }
    default: return refuse(400, UNKNOWN)
  }
})

/**
 * /ops/app-ads-image.json?size=BANNER — 그림의 크기를 읽어 규격을 확인하고, 운영 API 가 준 주소로 서버가 대신 올린 뒤 키를 돌려준다
 * (브라우저가 저장소에 직접 올리지 않는다).
 */
export const postImage = route('광고', async ({ request, url }) => {
  const size = need(keyOf(AD_SIZES), url.searchParams.get('size'), '규격을 고르세요.')
  const { type, bytes } = await readImage(request)
  const { width, height } = imageSize(bytes, type) ?? refuse(422, '이미지 크기를 읽지 못했습니다. 파일을 확인해 주세요.')
  if (!fitsSize(size, width, height)) refuse(422, `${AD_SIZES[size].label} 이미지여야 합니다. 올린 파일은 ${width}×${height} 입니다. (2~4배 크기도 됩니다)`)
  const { key, upload_url } = await adApi('/ad-images', z.object({ key: z.string(), upload_url: z.string() }), {
    method: 'POST', body: { size, width, height, content_type: type, size_bytes: bytes.length },
  })
  const put = await fetch(upload_url, { method: 'PUT', headers: { 'Content-Type': type }, body: bytes, signal: AbortSignal.timeout(30_000) })
  if (!put.ok) refuse(502, `이미지를 저장소에 올리지 못했습니다 (${put.status}).`)
  return { key, width, height }
})
