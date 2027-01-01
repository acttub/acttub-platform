/**
 * 앱 안 광고 관리(SOMA-876). 운영 API `/v2/admin/ads` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다).
 *
 * 숫자의 뜻: 노출 = 한 사람이 같은 광고를 한국 날짜 하루에 한 번 본 수(사람·일), 클릭 = 누른 횟수.
 * 둘 다 광고를 만든 뒤 합계이고, 날짜는 모두 한국 기준이다. AdMob(NETWORK) 노출·클릭은 여기 없다(AdMob 보고서).
 */
import { z } from 'astro/zod'
import { JPG } from 'image-size/types/jpg'
import { PNG } from 'image-size/types/png'
import { View } from 'image-size/types/view'
import { WEBP } from 'image-size/types/webp'
import { api, parseForm } from './admin-route'
import {
  AD_SIZES, AUDIENCE_LABEL, endOfKstDay, endsAtToDate, FREQUENCY, KIND_LABEL, PHASE_LABEL, SIZES, slotLabel, startOfKstDay, STATUS_LABEL,
  type AdSize,
} from './app-ads-view'
import { kstDate } from './days'
import { sum, text } from './rows'
import { count, fields, id, keyOf } from './schema'

const AD_TEXT_FIELDS = ['advertiser_name', 'headline', 'body', 'link_url', 'app_path'] as const
const IMAGE_FIELDS = SIZES.map((size) => AD_SIZES[size].field)
const words = z.string().nullable().catch(null)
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
  ...fields([...AD_TEXT_FIELDS, 'starts_at', 'ends_at'] as const, words),
  ...fields(IMAGE_FIELDS, words),
  ...fields(IMAGE_FIELDS.map((field) => `${field}_url` as const), words),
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
export const period = z.object({ from: date, to: date }).refine(({ from, to }) => from <= to)
const stats = z.object({ from: date, to: date, days: z.array(z.object({ day: date, ...tally })), ...tally })
const frequency = z.object(fields(FREQUENCY.map(({ name }) => name), z.int()))
export type Frequency = z.infer<typeof frequency>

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

export const isHttpLink = (value: string | null): boolean => !!value && value.length <= 2000 && /^https?:\/\/[^\s/$.?#][^\s]*$/i.test(value)
const IMAGE_REF = /^(?:ads\/(?:large_banner|banner|medium_rectangle)\/[0-9a-f-]{36}\.(?:png|jpg|webp)|https?:\/\/\S+)$/i

const integer = (min: number, max: number, message: string) => z.int(message).min(min, message).max(max, message)
const optionalText = z.preprocess(text, z.string().nullable())
const day = z.preprocess(text, z.iso.date('날짜는 YYYY-MM-DD 형식입니다.').nullable())
const percent = integer(0, 100, '노출 비율은 0~100 사이 정수입니다.')

// 칸의 순서가 첫 오류 순서다. 날짜 대조 뒤에 그림, 마지막에 종류별 필수값을 본다.
const adInput = z.object({
  kind: keyOf(KIND_LABEL, '종류는 직접 또는 우리 앱이어야 합니다.'),
  priority: z.preprocess((value) => Number(value ?? 0), integer(0, 1000, '우선순위는 0~1000 사이 정수입니다.')),
  share_percent: z.preprocess((value) => value == null || value === '' ? null : Number(value), percent.nullable()),
  start_date: day,
  end_date: day,
  ...fields(IMAGE_FIELDS, optionalText),
  ...fields(AD_TEXT_FIELDS, optionalText),
  slots: z.array(z.string().nullable().catch(null)).catch([])
    .transform((slots) => [...new Set(slots.filter((slot) => slot !== null))]),
  audience: keyOf(AUDIENCE_LABEL).catch('all'),
  status: status.optional().catch(undefined),
}, '광고 값이 없습니다.')
  .refine(({ start_date, end_date }) => !start_date || !end_date || start_date <= end_date, '종료일이 시작일보다 앞입니다.')
  .refine((ad) => IMAGE_FIELDS.every((key) => !ad[key] || IMAGE_REF.test(ad[key])), '이미지는 올린 파일이어야 합니다.')
  .refine((ad) => ad.kind !== 'direct' || ad.advertiser_name, '광고주 이름을 적어 주세요.')
  .refine((ad) => ad.kind !== 'direct' || isHttpLink(ad.link_url), '링크는 http:// 또는 https:// 로 시작해야 합니다.')
  .refine((ad) => ad.kind !== 'house' || ad.app_path?.startsWith('/'), '앱 안 경로는 / 로 시작해야 합니다. 예: /pro')
  .refine((ad) => ad.kind !== 'house' || ad.headline || IMAGE_FIELDS.some((key) => ad[key]), '이미지나 문구(제목) 중 하나는 필요합니다.')

export function buildAdBody(input: unknown) {
  const { kind, slots, audience, priority, share_percent, advertiser_name, headline, body, link_url, app_path,
    start_date, end_date, status, ...images } = parseForm(adInput, input)
  const direct = kind === 'direct'
  return {
    kind, slots, audience, priority,
    share_percent: share_percent ?? (direct ? 100 : 50),
    advertiser_name, headline, body,
    link_url: direct ? link_url : null,
    app_path: direct ? null : app_path,
    starts_at: start_date && startOfKstDay(start_date),
    ends_at: end_date && endOfKstDay(end_date),
    ...images,
    ...(status && { status }),
  }
}

const limits = Object.fromEntries(FREQUENCY.map(({ name, range, min, max }) =>
  [name, integer(min, max, `${range} 사이 정수여야 해요.`)])) as Record<keyof Frequency, ReturnType<typeof integer>>
const frequencyInput = z.object(limits, `${FREQUENCY[0].range} 사이 정수여야 해요.`)
export const buildFrequencyBody = (input: unknown) => parseForm(frequencyInput, input)

// ─── 그림 ─────────────────────────────────────────────────────────────

/** 신고한 형식의 판독기만 쓴다. 회전 표시와 관계없이 저장된 가로·세로를 보낸다. */
export function imageSize(bytes: Uint8Array, type: string): { width: number; height: number } | null {
  const reader = type === 'image/jpeg' ? JPG : type === 'image/png' ? PNG : type === 'image/webp' ? WEBP : null
  try {
    const view = View.from(bytes)
    if (!reader?.validate(view)) return null
    const { width, height } = reader.calculate(view)
    return { width, height }
  } catch {
    return null
  }
}

/** 규격 그대로이거나 같은 비율의 2~4배. */
export const fitsSize = (size: AdSize, width: number, height: number): boolean =>
  [1, 2, 3, 4].some((scale) => width === AD_SIZES[size].width * scale && height === AD_SIZES[size].height * scale)
