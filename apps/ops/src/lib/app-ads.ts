/**
 * 앱 안 광고 관리(SOMA-876). 운영 API `/v2/admin/ads` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다).
 *
 * 숫자의 뜻: 노출 = 한 사람이 같은 광고를 한국 날짜 하루에 한 번 본 수(사람·일), 클릭 = 누른 횟수.
 * 둘 다 광고를 만든 뒤 합계이고, 날짜는 모두 한국 기준이다. AdMob(NETWORK) 노출·클릭은 여기 없다(AdMob 보고서).
 */
import { z } from 'astro/zod'
import { api, check, refuse } from './admin-route'
import {
  AD_SIZES, AUDIENCE_LABEL, endOfKstDay, endsAtToDate, FREQUENCY, KIND_LABEL, PHASE_LABEL, SIZES, slotLabel, startOfKstDay, STATUS_LABEL,
  type AdSize, type Frequency,
} from './app-ads-view'
import { kstDate } from './days'
import { sum, text } from './rows'
import { count, id, keyOf } from './schema'

const IMAGE_FIELDS = SIZES.map((size) => AD_SIZES[size].field)
const words = z.string().nullable().catch(null)
const texts = <const Name extends string>(names: readonly Name[]) => Object.fromEntries(names.map((name) => [name, words])) as Record<Name, typeof words>
const tally = { impressions: count.catch(0), clicks: count.catch(0) }

export const status = keyOf(STATUS_LABEL)
export const ad = z.object({
  id,
  kind: keyOf(KIND_LABEL),
  status,
  slots: z.array(z.string()).catch([]),
  audience: keyOf(AUDIENCE_LABEL).catch('all'),
  priority: count.catch(0),
  /** 칸에서 이 광고가 나갈 비율(%). 직접 → 우리 앱 → AdMob 순서로 쌓인다. */
  share_percent: z.int().min(0).max(100).catch(50),
  ...texts(['advertiser_name', 'headline', 'body', 'link_url', 'app_path', 'starts_at', 'ends_at']),
  ...texts(IMAGE_FIELDS),
  ...texts(IMAGE_FIELDS.map((field) => `${field}_url` as const)),
  created_at: z.string().catch(''),
  ...tally,
}).transform((row) => ({ ...row, start_date: kstDate(row.starts_at), end_date: endsAtToDate(row.ends_at) }))
export type AppAd = z.infer<typeof ad>

const appAds = z.object({
  ads: z.array(ad),
  slots: z.array(z.object({
    key: z.string(),
    size: keyOf(AD_SIZES),
    phase: keyOf(PHASE_LABEL).transform((phase) => PHASE_LABEL[phase]),
    /** AdMob 전면 광고만 나가는 칸. 광고를 붙이지 않는다. */
    full_screen: z.boolean().catch(false),
    /** 칸에 지금 나가는 것과 그 몫(%). DIRECT·HOUSE 면 어느 광고인지 함께 온다. */
    showing: z.array(z.object({ kind: z.enum(['DIRECT', 'HOUSE', 'NETWORK', 'NONE']), ad_id: id.nullable().catch(null), percent: z.number() })),
  })),
}).transform(({ ads, slots }) => ({
  ads,
  slots: slots.map(({ full_screen: fullScreen, showing, ...slot }) => ({
    ...slot,
    fullScreen,
    label: slotLabel(slot.key),
    showing: showing.map(({ ad_id, ...share }) => ({ ...share, ad: ads.find((ad) => ad.id === ad_id) ?? null })),
  })),
}))
export type SlotShare = z.infer<typeof appAds>['slots'][number]['showing'][number]

const date = z.iso.date()
const isDate = (value: unknown): boolean => date.safeParse(value).success
export const period = z.object({ from: date, to: date }).refine(({ from, to }) => from <= to)
const stats = z.object({ from: date, to: date, days: z.array(z.object({ day: date, ...tally })), ...tally })
const frequency = z.object({ window_minutes: z.int(), window_cap: z.int(), first_day_cap: z.int() })

// ─── 운영 API ─────────────────────────────────────────────────────────

export const adApi = api('광고', { ad_not_found: '광고를 찾을 수 없습니다.' })
export const readAppAds = () => adApi('/ads', appAds)
export const readStats = (id: string, query: z.infer<typeof period>) => adApi(`/ads/${id}/stats`, stats, { query })

/** 광고들의 하루치 합. 하나라도 못 읽으면 합계를 믿을 수 없어 던진다. */
export async function readDay(ads: AppAd[], day: string) {
  const each = await Promise.all(ads.map(({ id }) => readStats(id, { from: day, to: day })))
  return { impressions: sum(each.map((row) => row.impressions)), clicks: sum(each.map((row) => row.clicks)) }
}

/** 빈도 상한을 읽는다. `change` 를 주면 바꾼다. */
export const adFrequency = (change?: Frequency) => adApi('/ad-settings', frequency, {
  ...(change && { method: 'PUT', body: change }),
  messages: { 404: '서버 반영 전이에요. 빈도 상한이 든 서버가 운영에 올라가면 여기서 바꿀 수 있어요.' },
})

// ─── 화면이 보낸 값 ───────────────────────────────────────────────────

const within = (value: unknown, min: number, max: number): boolean => Number.isInteger(value) && Number(value) >= min && Number(value) <= max
export const isHttpLink = (value: string | null): boolean => !!value && value.length <= 2000 && /^https?:\/\/[^\s/$.?#][^\s]*$/i.test(value)
const IMAGE_REF = /^(?:ads\/(?:large_banner|banner|medium_rectangle)\/[0-9a-f-]{36}\.(?:png|jpg|webp)|https?:\/\/\S+)$/i

/** 읽기 쉬운 글로 먼저 거른다. 칸 이름과 칸 규격 그림까지 보는 최종 검사는 운영 API 가 한다. */
export function buildAdBody(input: unknown) {
  if (!input || typeof input !== 'object') refuse(422, '광고 값이 없습니다.')
  const raw = input as Record<string, unknown>
  const { kind, share_percent: share } = raw
  const direct = kind === 'direct'
  const priority = Number(raw.priority ?? 0)
  const percent = share === undefined || share === null || share === '' ? (direct ? 100 : 50) : Number(share)
  const [start, end, advertiser, headline, link, path] =
    ['start_date', 'end_date', 'advertiser_name', 'headline', 'link_url', 'app_path'].map((name) => text(raw[name]))
  const images = IMAGE_FIELDS.map((field) => [field, text(raw[field])] as const)
  check([
    [!direct && kind !== 'house', '종류는 직접 또는 우리 앱이어야 합니다.'],
    [!within(priority, 0, 1000), '우선순위는 0~1000 사이 정수입니다.'],
    [!within(percent, 0, 100), '노출 비율은 0~100 사이 정수입니다.'],
    [[start, end].some((day) => day && !isDate(day)), '날짜는 YYYY-MM-DD 형식입니다.'],
    [start && end && end < start, '종료일이 시작일보다 앞입니다.'],
    [images.some(([, image]) => image && !IMAGE_REF.test(image)), '이미지는 올린 파일이어야 합니다.'],
    [direct && !advertiser, '광고주 이름을 적어 주세요.'],
    [direct && !isHttpLink(link), '링크는 http:// 또는 https:// 로 시작해야 합니다.'],
    [!direct && !path?.startsWith('/'), '앱 안 경로는 / 로 시작해야 합니다. 예: /pro'],
    [!direct && !headline && !images.some(([, image]) => image), '이미지나 문구(제목) 중 하나는 필요합니다.'],
  ])
  return {
    kind,
    slots: Array.isArray(raw.slots) ? [...new Set(raw.slots.filter((slot) => typeof slot === 'string'))] : [],
    audience: keyOf(AUDIENCE_LABEL).catch('all').parse(raw.audience),
    priority,
    share_percent: percent,
    advertiser_name: advertiser,
    headline,
    body: text(raw.body),
    link_url: direct ? link : null,
    app_path: direct ? null : path,
    starts_at: start && startOfKstDay(start),
    ends_at: end && endOfKstDay(end),
    ...Object.fromEntries(images),
    ...(status.safeParse(raw.status).success && { status: raw.status }),
  }
}

export function buildFrequencyBody(input: unknown): Frequency {
  const { window_minutes, window_cap, first_day_cap } = (input ?? {}) as Frequency
  const body = { window_minutes, window_cap, first_day_cap }
  check(FREQUENCY.map(({ name, range, min, max }) => [!within(body[name], min, max), `${range} 사이 정수여야 해요.`]))
  return body
}

// ─── 그림 ─────────────────────────────────────────────────────────────

/** PNG·JPEG·WebP 파일 머리에서 가로·세로를 읽는다. 형식이 다르거나 중간에 끊긴 파일이면 null. */
export function imageSize(bytes: Uint8Array, type: string): { width: number; height: number } | null {
  const file = Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  const says = (at: number, mark: string) => file.toString('latin1', at, at + mark.length) === mark
  try {
    if (type === 'image/png' && says(0, '\x89PNG') && says(12, 'IHDR')) return { width: file.readUInt32BE(16), height: file.readUInt32BE(20) }
    if (type === 'image/webp' && says(0, 'RIFF') && says(8, 'WEBP')) {
      if (says(12, 'VP8 ')) return { width: file.readUInt16LE(26) & 0x3fff, height: file.readUInt16LE(28) & 0x3fff }
      if (says(12, 'VP8L')) return { width: (file.readUInt32LE(21) & 0x3fff) + 1, height: ((file.readUInt32LE(21) >> 14) & 0x3fff) + 1 }
      if (says(12, 'VP8X')) return { width: file.readUIntLE(24, 3) + 1, height: file.readUIntLE(27, 3) + 1 }
    }
    if (type === 'image/jpeg' && says(0, '\xff\xd8')) {
      // 0xff 와 종류 한 글자로 시작하는 조각이 이어진다. 크기가 든 조각(C0~CF, 표 셋은 빼고)이 나올 때까지 길이만큼 건너뛴다.
      for (let at = 2; file[at] === 0xff;) {
        const marker = file[at + 1]
        if (marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker)) return { width: file.readUInt16BE(at + 7), height: file.readUInt16BE(at + 5) }
        const alone = marker === 0x01 || (marker >= 0xd0 && marker <= 0xd8)
        at += marker === 0xff ? 1 : alone ? 2 : 2 + file.readUInt16BE(at + 2)
      }
    }
  } catch {}
  return null
}

/** 규격 그대로이거나 같은 비율의 2~4배. */
export const fitsSize = (size: AdSize, width: number, height: number): boolean =>
  [1, 2, 3, 4].some((scale) => width === AD_SIZES[size].width * scale && height === AD_SIZES[size].height * scale)
