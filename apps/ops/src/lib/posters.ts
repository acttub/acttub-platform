/** 앱을 열 때 뜨는 공지(docs/specs/app/poster.md). 지우는 길은 없고 끄기만 한다. 여기서 고치지 않는 칸(배지, 각주, 소리, 순서)은 보내지 않아 그대로 남는다. */
import { z } from 'astro/zod'
import { api, need, parseForm, putImage, type Done } from './admin-route'
import { kstDate, kstHm } from './days'
import { at, text } from './rows'
import { id, keyOf, time } from './schema'
import { dayWord } from './words'

export const FREQUENCIES = { once: '한 번만', daily: '하루 한 번', every: '앱을 열 때마다' }
export const ACTIONS = { none: '버튼 없음', route: '앱 화면으로', url: '웹 주소로', cloud_voice_enable: '고품질 목소리 켜기' }
export const LANGUAGES: Record<string, string> = { en: '영어로 쓰는 사람', ko: '한국어로 쓰는 사람' }
export const ACTY = 'asset:mascot-reading'

const words = z.string().nullish().transform((value) => value || null)
const poster = z.object({
  id, active: z.boolean(), starts_at: time.nullish(), ends_at: time.nullish(), platforms: z.array(z.string()), locale: words, min_app_version: words,
  frequency: keyOf(FREQUENCIES), audience: z.string(), title: z.string(), body: words, image: words, cta_label: words, cta_action: keyOf(ACTIONS), cta_target: words,
})
export type Poster = z.infer<typeof poster>

const call = api('공지', {
  poster_not_found: '이 공지가 없어요. 목록을 다시 불러와 주세요.',
  duplicate_poster: '조금 전에 누른 것으로 이미 저장됐어요. 공지 목록을 확인해 주세요.',
})
export const readPosters = async (): Promise<Poster[]> => (await call('/posters', z.object({ posters: z.array(poster) }))).posters

const PHONES: Record<string, string> = { ios: 'iPhone', android: '안드로이드' }
export const toWhom = (row: Poster): string => [
  row.platforms.length === 1 && PHONES[row.platforms[0]], row.locale && (LANGUAGES[row.locale] ?? row.locale), row.min_app_version && `${row.min_app_version}부터`,
  row.audience === 'cloud_voice_off' && '아직 켜지 않은 사람',
].filter(Boolean).join(' · ') || '모두'

/** 끝나는 시각은 그 순간을 뺀 것이라, 0시에 끝나면 전날까지 보인다. */
const lastDay = (row: Poster) => row.ends_at && kstDate(at(row.ends_at) - 1)!
export const isOver = (row: Poster, now = Date.now()): boolean => !!row.ends_at && at(row.ends_at) <= now
export function spanOf(row: Poster, now = Date.now()): string {
  const today = kstDate(now)!, [from, to] = [kstDate(row.starts_at), lastDay(row)].map((day) => day && dayWord(day, today))
  return from && to ? `${from} – ${to}` : to ? `${to}까지` : from && at(row.starts_at) > now ? `${from}부터` : '끝나는 날 없음'
}
const turned = (row: Poster, now: number): string => !row.active ? '공지를 껐어요'
  : isOver(row, now) ? '공지를 켰지만 보이는 기간이 끝나서 앱에는 안 보여요'
  : `공지를 켰어요. ${row.starts_at && at(row.starts_at) > now ? `${dayWord(kstDate(row.starts_at)!, kstDate(now)!)}부터` : '지금부터'} 보여요`

const turning = z.object({ id, on: z.literal('1').optional() })
export async function turnPoster(sent: unknown, now = Date.now()): Promise<Done> {
  const { id: key, on } = need(turning, sent, '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.')
  const row = await call(`/posters/${key}`, poster, { method: 'PATCH', body: { active: !!on } })
  return { done: turned(row, now), undo: { id: key, ...(!on && { on: '1' }) } }
}

/** 화면의 날짜와 시각 칸(한국 시각)과 서버의 시각을 오간다. */
export const toField = (value: string | null | undefined): string => (value ? kstHm(value).replace(' ', 'T') : '')
const moment = z.string().regex(/^(\d{4}-\d\d-\d\dT\d\d:\d\d)?$/, '날짜와 시각을 다시 골라 주세요.').default('').transform((value) => (value ? `${value}:00+09:00` : null))
const line = z.preprocess(text, z.string().nullable())

const form = z.object({
  title: z.string().trim().min(1, '공지 제목을 적어 주세요.'), body: line,
  picture: z.enum(['none', 'acty', 'upload']), image: line,
  cta_action: keyOf(ACTIONS), cta_label: line, cta_target: line,
  platforms: z.array(z.enum(['ios', 'android']), 'iPhone과 안드로이드 가운데 하나는 골라 주세요.').min(1),
  locale: z.string().optional(), newer: z.string().optional(), min_app_version: line,
  frequency: keyOf(FREQUENCIES), starts_at: moment, ends_at: moment, active: z.enum(['1', '']),
})
  .refine((sent) => sent.picture !== 'upload' || sent.image, '올릴 그림을 골라 주세요.')
  .refine((sent) => sent.cta_action === 'none' || sent.cta_label, '버튼에 적을 글을 적어 주세요.')
  .refine((sent) => sent.cta_action !== 'route' || sent.cta_target?.startsWith('/'), '앱 화면 주소는 / 로 시작해요. 예: /reading')
  .refine((sent) => sent.cta_action !== 'url' || (URL.canParse(sent.cta_target ?? '') && sent.cta_target!.startsWith('https://')), '웹 주소는 https:// 로 시작해요.')
  .refine((sent) => !sent.newer || /^\d+(\.\d+)*$/.test(sent.min_app_version ?? ''), '몇 버전부터인지 적어 주세요. 예: 1.2.1')
  .refine((sent) => !sent.starts_at || !sent.ends_at || sent.starts_at < sent.ends_at, '끝나는 때가 시작하는 때보다 앞이에요.')

const naming = z.object({ id: id.optional(), request_id: id, was_action: z.string().optional(), audience: z.string().optional() })
export async function savePoster(sent: unknown, now = Date.now()): Promise<Done> {
  const own = need(naming, sent, '보낸 값이 올바르지 않아요. 화면을 새로 열어 주세요.')
  const { picture, newer, active, ...ad } = parseForm(form, sent)
  const body = {
    ...ad,
    active: active === '1',
    image: { none: null, acty: ACTY, upload: ad.image }[picture],
    locale: ad.locale ?? null,
    min_app_version: newer ? ad.min_app_version : null,
    ...(ad.cta_action === 'none' && { cta_label: null }),
    cta_target: ad.cta_action === 'route' || ad.cta_action === 'url' ? ad.cta_target : null,
    // 고품질 목소리를 켜는 공지는 아직 켜지 않은 사람에게만 보인다. 버튼을 그대로 두고 고치면 보이는 사람도 그대로 둔다.
    audience: own.id && own.was_action === ad.cta_action ? own.audience : ad.cta_action === 'cloud_voice_enable' ? 'cloud_voice_off' : 'all',
  }
  // slug 은 기기가 「오늘 하루 안 보기」를 적어 두는 이름이다. 같은 것을 두 번 보내면 서버가 막도록 화면마다 하나만 만든다.
  const row = own.id ? await call(`/posters/${own.id}`, poster, { method: 'PATCH', body })
    : await call('/posters', poster, { method: 'POST', body: { slug: `notice-${kstDate(now)}-${own.request_id.slice(0, 8)}`, ...body } })
  return { done: row.active ? turned(row, now) : '꺼 둔 채 저장했어요', go: row.active ? '/ops/posters' : '/ops/posters?tab=off' }
}

/** 서버가 준 주소로 대신 올리고 공지에 적을 이름을 준다. */
export async function uploadPosterImage(type: string, bytes: Uint8Array<ArrayBuffer>): Promise<{ key: string }> {
  const { key, upload_url } = await call('/poster-images', z.object({ key: z.string(), upload_url: z.string() }), { method: 'POST', body: { content_type: type, size_bytes: bytes.length } })
  await putImage(upload_url, type, bytes)
  return { key }
}
