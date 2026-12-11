import { isLoggedIn } from './admin-auth'
import {
  AD_SIZES, IMAGE_TYPES, MAX_IMAGE_BYTES, AppAdError, addDays, adminCall, buildAdBody, fitsSize, imageSize, isAdId, isDate,
  kstToday, parseAd, parseStats, readAppAds, type AdSize,
} from './app-ads'
import { buildFrequencyBody, FREQUENCY_PENDING, parseFrequency } from './app-ads-frequency'

const headers = {
  'Cache-Control': 'private, no-store',
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow',
}
const json = (body: unknown, status = 200) => Response.json(body, { status, headers })

type Dependencies = {
  authenticate?: (request: Request) => Promise<boolean>
  call?: typeof adminCall
  list?: typeof readAppAds
  upload?: typeof fetch
}

/** 같은 사이트에서 온 요청인가(쿠키가 SameSite=Strict 라 한 번 더 확인하는 정도). */
function sameOrigin(request: Request, url: URL): boolean {
  const origin = request.headers.get('origin')
  return !origin || origin === url.origin
}

function fail(error: unknown): Response {
  if (error instanceof AppAdError) return json({ error: error.message }, error.status === 422 ? 422 : 502)
  return json({ error: '광고 요청을 처리하지 못했습니다.' }, 502)
}

/** /ops/app-ads.json — GET ?action=list|stats, POST {action: create|update, ...}. 로그인한 요청만 운영 API로 넘긴다. */
export function createAppAdsHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const call = dependencies.call ?? adminCall
  const list = dependencies.list ?? readAppAds

  /** 빈도 설정 읽기·쓰기. 운영 API에 경로가 아직 없으면(404) 오류 대신 pending 으로 알린다. */
  async function frequency(run: () => Promise<unknown>): Promise<Response> {
    try {
      const settings = parseFrequency(await run())
      return settings ? json({ settings }) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
    } catch (error) {
      if (error instanceof AppAdError && error.upstream === 404) return json({ settings: null, pending: true, message: FREQUENCY_PENDING })
      throw error
    }
  }

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) return json({ error: '로그인이 필요합니다.' }, 401)
    try {
      if (request.method === 'GET') {
        const action = url.searchParams.get('action') ?? 'list'
        if (action === 'list') return json({ ads: await list() })
        if (action === 'settings') return await frequency(() => call('/ad-settings'))
        if (action === 'stats') {
          const id = url.searchParams.get('id')
          if (!isAdId(id)) return json({ error: '올바르지 않은 광고입니다.' }, 400)
          const to = url.searchParams.get('to') || kstToday()
          const from = url.searchParams.get('from') || addDays(to, -29)
          if (!isDate(from) || !isDate(to) || from > to) return json({ error: '기간을 확인해 주세요.' }, 400)
          const stats = parseStats(await call(`/ads/${id}/stats`, { query: { from, to } }))
          return stats ? json(stats) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
        }
        return json({ error: '알 수 없는 요청입니다.' }, 400)
      }
      if (request.method !== 'POST') return json({ error: '지원하지 않는 요청입니다.' }, 405)
      if (!sameOrigin(request, url)) return json({ error: '같은 사이트에서만 보낼 수 있습니다.' }, 403)
      const input = (await request.json().catch(() => null)) as Record<string, unknown> | null
      if (!input || typeof input !== 'object') return json({ error: '요청 본문이 올바르지 않습니다.' }, 400)

      if (input.action === 'settings') {
        const checked = buildFrequencyBody(input.settings)
        if (!checked.ok) return json({ error: checked.error }, 422)
        return await frequency(() => call('/ad-settings', { method: 'PUT', body: checked.body }))
      }
      if (input.action === 'create') {
        const checked = buildAdBody(input.ad)
        if (!checked.ok) return json({ error: checked.error }, 422)
        const ad = parseAd(await call('/ads', { method: 'POST', body: checked.body }))
        return ad ? json({ ad }) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
      }
      if (input.action === 'update') {
        if (!isAdId(input.id)) return json({ error: '올바르지 않은 광고입니다.' }, 400)
        const checked = buildAdBody(input.ad)
        if (!checked.ok) return json({ error: checked.error }, 422)
        const ad = parseAd(await call(`/ads/${input.id}`, { method: 'PATCH', body: checked.body }))
        return ad ? json({ ad }) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
      }
      if (input.action === 'status') {
        if (!isAdId(input.id)) return json({ error: '올바르지 않은 광고입니다.' }, 400)
        if (input.status !== 'active' && input.status !== 'paused' && input.status !== 'ended') return json({ error: '상태는 켜기·멈춤·종료 중 하나입니다.' }, 400)
        const ad = parseAd(await call(`/ads/${input.id}`, { method: 'PATCH', body: { status: input.status } }))
        return ad ? json({ ad }) : json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
      }
      return json({ error: '알 수 없는 요청입니다.' }, 400)
    } catch (error) {
      return fail(error)
    }
  }
}

/**
 * /ops/app-ads-image.json?size=BANNER — 이미지 파일(본문 그대로)을 받아 크기를 읽어 규격을 확인하고,
 * 운영 API가 준 올리기 주소로 서버가 대신 올린 뒤 키를 돌려준다(브라우저가 스토리지에 직접 올리지 않는다).
 */
export function createAppAdImageHandler(dependencies: Dependencies = {}) {
  const authenticate = dependencies.authenticate ?? isLoggedIn
  const call = dependencies.call ?? adminCall
  const upload = dependencies.upload ?? fetch

  return async (request: Request, url = new URL(request.url)): Promise<Response> => {
    if (!(await authenticate(request))) return json({ error: '로그인이 필요합니다.' }, 401)
    if (request.method !== 'POST') return json({ error: '지원하지 않는 요청입니다.' }, 405)
    if (!sameOrigin(request, url)) return json({ error: '같은 사이트에서만 보낼 수 있습니다.' }, 403)
    const size = url.searchParams.get('size') as AdSize | null
    if (!size || !(size in AD_SIZES)) return json({ error: '규격을 고르세요.' }, 400)
    const type = (request.headers.get('content-type') ?? '').split(';')[0].trim().toLowerCase()
    if (!(IMAGE_TYPES as readonly string[]).includes(type)) return json({ error: '이미지는 PNG·JPEG·WebP만 올릴 수 있습니다.' }, 415)
    const bytes = new Uint8Array(await request.arrayBuffer())
    if (bytes.length === 0) return json({ error: '파일이 비어 있습니다.' }, 400)
    if (bytes.length > MAX_IMAGE_BYTES) return json({ error: '이미지는 2MB까지 올릴 수 있습니다.' }, 413)
    const dimensions = imageSize(bytes, type)
    if (!dimensions) return json({ error: '이미지 크기를 읽지 못했습니다. 파일을 확인해 주세요.' }, 422)
    if (!fitsSize(size, dimensions.width, dimensions.height)) {
      const spec = AD_SIZES[size]
      return json({ error: `${spec.label} 이미지여야 합니다. 올린 파일은 ${dimensions.width}×${dimensions.height} 입니다. (2~4배 크기도 됩니다)` }, 422)
    }
    try {
      const slot = (await call('/ad-images', {
        method: 'POST',
        body: { size, width: dimensions.width, height: dimensions.height, content_type: type, size_bytes: bytes.length },
      })) as { key?: unknown; upload_url?: unknown }
      if (typeof slot?.key !== 'string' || typeof slot.upload_url !== 'string') return json({ error: '운영 API 응답 형식이 달라졌습니다.' }, 502)
      const put = await upload(slot.upload_url, { method: 'PUT', headers: { 'Content-Type': type }, body: bytes, signal: AbortSignal.timeout(30_000) })
      if (!put.ok) return json({ error: `이미지를 저장소에 올리지 못했습니다 (${put.status}).` }, 502)
      return json({ key: slot.key, width: dimensions.width, height: dimensions.height })
    } catch (error) {
      return fail(error)
    }
  }
}

export const handleAppAds = createAppAdsHandler()
export const handleAppAdImage = createAppAdImageHandler()
