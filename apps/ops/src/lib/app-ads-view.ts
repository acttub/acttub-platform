/** 광고의 이름표와 계산. 서버와 화면 스크립트가 함께 쓰므로 순수한 것만 둔다. 날짜는 모두 한국 날짜다. */
import type { AppAd, SlotShare } from './app-ads'
import { addDays, kstDate } from './days'
import { num } from './format'
import { by } from './rows'
import { dayWord } from './words'

export const AD_SIZES = {
  LARGE_BANNER: { width: 320, height: 100, label: '띠', field: 'image_large_banner' },
  BANNER: { width: 320, height: 50, label: '얇은 띠', field: 'image_banner' },
  MEDIUM_RECTANGLE: { width: 300, height: 250, label: '네모', field: 'image_medium_rectangle' },
} as const
export type AdSize = keyof typeof AD_SIZES
export const SIZES = Object.keys(AD_SIZES) as AdSize[]
export const sizeText = (size: AdSize): string => `${AD_SIZES[size].width}×${AD_SIZES[size].height}`

export const STATUS_LABEL = { active: '켜짐', paused: '멈춤', ended: '끝남' }
export const KIND_LABEL = { direct: '직접 받은 광고', house: '우리 앱 광고' }
export const AUDIENCE_LABEL = { all: '모두', free: '무료로 쓰는 사람만', pro: 'Pro만 (나가지 않아요)' }

/** 칸의 한국어 이름. 어떤 칸이 있고 크기가 무엇인지는 서버가 알려 준다. */
const SLOT_LABELS: Record<string, string> = {
  home_top: '홈 위',
  reading_tab_top: '리딩 탭 위',
  challenges_tab_top: '챌린지 탭 위',
  challenge_detail_top: '챌린지 안 위',
  community_list_top: '게시판 맨 아래',
  auditions_top: '오디션 목록 위',
  admissions_top: '입시 목록 위',
  admission_detail_top: '입시 소식 안 위',
  archive_top: '보관함 위',
  saved_videos_top: '저장한 영상 위',
  profile_top: '프로필 위',
  settings_top: '설정 위',
  notifications_top: '알림 위',
  line_search_top: '대사 찾기 위',
  analyzing_wait: '영상 분석을 기다리는 동안',
  voice_prepare_wait: '상대 목소리를 준비하는 동안',
  upload_wait: '영상을 올리는 동안',
  script_parse_wait: '대본을 나누는 동안',
  coaching_done: '코칭 끝',
  challenge_upload_done: '챌린지에 올린 뒤',
  analyzing_wait_full: '영상 분석을 시작할 때',
  script_parse_full: '대본 나누기를 시작할 때',
  reading_done_full: '리딩을 마친 뒤',
  coaching_done_full: '코칭을 마친 뒤',
}
export const slotLabel = (key: string): string => SLOT_LABELS[key] ?? key
/** 목록의 한 줄에 들어가게 둘까지만 적는다. */
export const slotsWord = (slots: string[]): string =>
  !slots.length ? '정하지 않았어요' : slots.slice(0, 2).map(slotLabel).join(', ') + (slots.length > 2 ? ` 밖에 ${slots.length - 2}곳` : '')

/** 우리 앱 광고에서 자주 여는 앱 화면. `/auditions` 는 새 앱에서 커뮤니티 탭 「오디션」 분류로 넘어가고, 옛 앱에는 그 화면이 있다(SOMA-1268). */
export const APP_PATHS = { '/pro': 'Pro 안내', '/challenges': '챌린지', '/reading': '리딩', '/auditions': '오디션', '/admissions': '입시' }

/** 한 사람에게 광고가 얼마나 자주 뜨나. 화면의 칸과 저장 전 검사가 같은 범위를 본다. */
export const FREQUENCY = [
  { name: 'window_minutes', label: '몇 분 동안', range: '시간은 1분부터 1,440분까지', min: 1, max: 1440 },
  { name: 'window_cap', label: '한 사람에게 많아도', range: '개수는 0개부터 100개까지', min: 0, max: 100 },
  { name: 'first_day_cap', label: '가입한 날에는 많아도', range: '가입한 날의 개수는 0개부터 100개까지', min: 0, max: 100 },
] as const
/** 1440분은 「24시간」, 90분은 「90분」. */
export const windowLabel = (minutes: number): string => (minutes >= 60 && minutes % 60 === 0 ? `${minutes / 60}시간` : `${minutes}분`)

/** 시작일은 그날 0시부터, 종료일은 그날 24시까지다. 종료 시각은 다음 날 0시로 저장한다. */
export const startOfKstDay = (date: string): string => new Date(`${date}T00:00:00+09:00`).toISOString()
export const endOfKstDay = (date: string): string => startOfKstDay(addDays(date, 1))
export const endsAtToDate = (iso: string | null): string | null => kstDate(iso && Date.parse(iso) - 1)

/** 지금의 모습. 기간이 지난 광고는 서버에 켜진 것으로 남아 있어도 끝난 것이다. */
export const stateOf = (ad: AppAd, now = Date.now()): AppAd['status'] => (ad.ends_at && Date.parse(ad.ends_at) <= now ? 'ended' : ad.status)
/** 켜져 있지만 시작하는 날이 아직이다. */
export const isWaiting = (ad: AppAd, now = Date.now()): boolean => stateOf(ad, now) === 'active' && !!ad.starts_at && Date.parse(ad.starts_at) > now

/** 켜져 있고 오늘부터 7일 안에 끝나는 광고. 빨리 끝나는 순. */
export function endingSoon(ads: AppAd[], now = Date.now()): AppAd[] {
  const limit = addDays(kstDate(now)!, 7)
  return ads.filter((ad) => stateOf(ad, now) === 'active' && ad.end_date && ad.end_date <= limit).sort(by((ad) => ad.end_date!))
}
/** 어제나 그저께 보였을 수 있는 광고. 오래전에 끝낸 것까지 하나하나 묻지 않는다. */
export function ranLately(ad: AppAd, now = Date.now()): boolean {
  const from = Date.parse(startOfKstDay(addDays(kstDate(now)!, -2))), today = Date.parse(startOfKstDay(kstDate(now)!))
  if (ad.impressions + ad.clicks === 0 || (ad.starts_at && Date.parse(ad.starts_at) >= today) || (ad.ends_at && Date.parse(ad.ends_at) <= from)) return false
  return ad.status === 'active' || !ad.updated_at || Date.parse(ad.updated_at) >= from
}

/** 우선순위 높은 것부터, 같으면 최근 것부터. */
export const sortAds = (ads: AppAd[]): AppAd[] =>
  [...ads].sort((a, b) => b.priority - a.priority || b.created_at.localeCompare(a.created_at))

/** 「100번 보면 4번 눌러요」. 드물게 누르면 1,000번으로 센다. */
export function clickWord(impressions: number, clicks: number): string {
  if (!clicks || !impressions) return '아직 누른 사람이 없어요'
  const each = clicks / impressions < 0.01 ? 1000 : 100
  return `${num(each)}번 보면 ${num(Math.max(1, Math.round((clicks / impressions) * each)))}번 눌러요`
}

export const adName = (ad: AppAd | null): string => ad?.advertiser_name || ad?.headline || '이름 없는 광고'
const shortLink = (link: string) => link.replace(/^https?:\/\/(www\.)?/i, '').replace(/\/$/, '')
/** 누르면 열리는 곳. 우리 앱 화면은 아는 이름으로 적는다. */
export const opensWord = (ad: AppAd): string => ad.link_url ? shortLink(ad.link_url) : APP_PATHS[ad.app_path as keyof typeof APP_PATHS] ?? ad.app_path ?? '—'
/** 이름 아래 한 줄. 적은 글이 없으면 열리는 곳으로 알아본다. */
export const aboutAd = (ad: AppAd): string => (ad.advertiser_name && ad.headline) || opensWord(ad)
export function spanOf(ad: AppAd, now = Date.now()): string {
  const today = kstDate(now)!, [from, to] = [ad.start_date, ad.end_date].map((day) => day && dayWord(day, today))
  return from && to ? `${from} – ${to}` : to ? `${to}까지` : from ? `${from}부터` : '끝나는 날 없음'
}

/** 「보기 연기학원 70% · 구글 광고 30%」. 몫은 서버가 계산한 값 그대로다. */
export function shareWord(showing: SlotShare[]): string {
  const [only, ...rest] = showing
  if (!only || (!rest.length && only.kind === 'NONE')) return '꺼 두었어요'
  const name = ({ kind, ad }: SlotShare) => (kind === 'NETWORK' ? '구글 광고' : kind === 'NONE' ? '빈 자리' : adName(ad))
  if (!rest.length) return only.kind === 'NETWORK' ? '구글 광고만 나와요' : name(only)
  return showing.map((each) => `${name(each)} ${each.percent}%`).join(' · ')
}

export const bannerUrl = (ad: AppAd, size: AdSize): string | null => ad[`${AD_SIZES[size].field}_url`]
/** 목록에 보일 그림. 띠, 얇은 띠, 네모 순으로 있는 것. */
export const thumbOf = (ad: AppAd): { url: string; size: AdSize } | null =>
  SIZES.flatMap((size) => { const url = bannerUrl(ad, size); return url ? [{ url, size }] : [] })[0] ?? null
