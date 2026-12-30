/** 광고 관리(SOMA-876)의 이름표와 계산. 서버와 화면 스크립트가 함께 쓰므로 순수한 것만 둔다. 날짜는 모두 한국 날짜다. */
import type { AppAd, SlotShare } from './app-ads'
import { addDays, kstDate } from './days'
import { by } from './rows'

export const AD_SIZES = {
  LARGE_BANNER: { width: 320, height: 100, label: '큰 배너 320×100', field: 'image_large_banner' },
  BANNER: { width: 320, height: 50, label: '배너 320×50', field: 'image_banner' },
  MEDIUM_RECTANGLE: { width: 300, height: 250, label: '중간 사각형 300×250', field: 'image_medium_rectangle' },
} as const
export type AdSize = keyof typeof AD_SIZES
export const SIZES = Object.keys(AD_SIZES) as AdSize[]
export const sizeText = (size: AdSize): string => `${AD_SIZES[size].width}×${AD_SIZES[size].height}`

export const STATUS_LABEL = { active: '진행 중', paused: '멈춤', ended: '종료' }
export const KIND_LABEL = { direct: '직접', house: '우리 앱' }
export const AUDIENCE_LABEL = { all: '모두', free: '무료 사용자만', pro: 'Pro만 (나가지 않음)' }
export const PHASE_LABEL = { BROWSE: '둘러보기', PRACTICE: '연습 중' }

/** 칸의 한국어 이름. 어떤 칸이 있고 규격이 무엇인지는 서버가 알려 준다. */
const SLOT_LABELS: Record<string, string> = {
  auditions_top: '오디션 목록 위',
  admissions_top: '입시 목록 위',
  admission_detail_top: '입시 상세 위',
  reading_tab_top: '리딩 탭 위',
  challenges_tab_top: '챌린지 탭 위',
  challenge_detail_top: '챌린지 상세 위',
  archive_top: '보관함 위',
  saved_videos_top: '저장한 영상 위',
  home_top: '홈 위',
  profile_top: '프로필 위',
  settings_top: '설정 위',
  notifications_top: '알림 위',
  line_search_top: '대사 검색 위',
  community_list_top: '게시판 목록 위',
  analyzing_wait: '분석 기다리는 중',
  voice_prepare_wait: '목소리 준비 기다리는 중',
  upload_wait: '업로드 기다리는 중',
  script_parse_wait: '대본 읽는 중',
  coaching_done: '코칭 끝난 뒤',
  challenge_upload_done: '챌린지 올린 뒤',
  analyzing_wait_full: '분석 시작 전면',
  script_parse_full: '대본 읽기 시작 전면',
  reading_done_full: '리딩 끝난 뒤 전면',
  coaching_done_full: '코칭 끝난 뒤 전면',
}
export const slotLabel = (key: string): string => SLOT_LABELS[key] ?? key

/** 우리 앱 광고에서 자주 쓰는 앱 안 경로. `/auditions` 는 새 앱에서 커뮤니티 탭 「오디션」 분류로 넘어가고, 옛 앱에는 그 화면이 있다(SOMA-1268). */
export const APP_PATHS = ['/pro', '/challenges', '/reading', '/auditions', '/admissions']

/** 한 사람에게 광고가 뜨는 빈도 상한. 화면의 칸과 저장 전 검사가 같은 범위를 본다. */
export const FREQUENCY = [
  { name: 'window_minutes', label: '시간 (분)', range: '시간은 1~1440분', min: 1, max: 1440 },
  { name: 'window_cap', label: '그동안 최대 (개)', range: '개수는 0~100', min: 0, max: 100 },
  { name: 'first_day_cap', label: '가입 첫날 최대 (개)', range: '가입 첫날 개수는 0~100', min: 0, max: 100 },
] as const
export type Frequency = Record<(typeof FREQUENCY)[number]['name'], number>
/** 1440분은 「24시간」, 90분은 「90분」. */
export const windowLabel = (minutes: number): string => (minutes >= 60 && minutes % 60 === 0 ? `${minutes / 60}시간` : `${minutes}분`)
export const frequencyLabel = ({ window_minutes, window_cap, first_day_cap }: Frequency): string =>
  `${windowLabel(window_minutes)}에 ${window_cap}개까지 · 가입 첫날 ${first_day_cap}개`

/** 시작일은 그날 0시부터, 종료일은 그날 24시까지다. 종료 시각은 다음 날 0시로 저장한다. */
export const startOfKstDay = (date: string): string => new Date(`${date}T00:00:00+09:00`).toISOString()
export const endOfKstDay = (date: string): string => startOfKstDay(addDays(date, 1))
export const endsAtToDate = (iso: string | null): string | null => kstDate(iso && Date.parse(iso) - 1)

/** 지금 켜져 있다 = 진행 중 상태이고 기간 안. */
export const isLive = (ad: AppAd, now = Date.now()): boolean =>
  ad.status === 'active' && (!ad.starts_at || Date.parse(ad.starts_at) <= now) && (!ad.ends_at || now < Date.parse(ad.ends_at))

export function liveSummary(ads: AppAd[], now = Date.now()) {
  const live = ads.filter((ad) => isLive(ad, now))
  const direct = live.filter((ad) => ad.kind === 'direct').length
  return { total: live.length, direct, house: live.length - direct }
}

/** 켜져 있고 오늘부터 7일 안에 끝나는 광고. 빨리 끝나는 순. */
export function endingSoon(ads: AppAd[], now = Date.now()): AppAd[] {
  const limit = addDays(kstDate(now)!, 7)
  return ads.filter((ad) => isLive(ad, now) && ad.end_date && ad.end_date <= limit).sort(by((ad) => ad.end_date!))
}

/** 우선순위 높은 것부터, 같으면 최근 것부터. */
export const sortAds = (ads: AppAd[]): AppAd[] =>
  [...ads].sort((a, b) => b.priority - a.priority || b.created_at.localeCompare(a.created_at))

/** 클릭률(%). 노출이 0이면 null. */
export const clickRate = (impressions: number, clicks: number): string | null =>
  impressions > 0 ? `${((clicks / impressions) * 100).toFixed(1)}%` : null

export const adName = (ad: AppAd | null): string => ad?.advertiser_name || ad?.headline || '(이름 없음)'

/** 「ACTI 20% · Pro 홍보 30% · AdMob 50%」. 몫은 서버가 계산한 값 그대로다. */
export const shareText = (showing: SlotShare[]): string =>
  showing.map(({ kind, ad, percent }) => `${kind === 'NETWORK' ? 'AdMob' : kind === 'NONE' ? '안 나감' : adName(ad)} ${percent}%`).join(' · ')

export const bannerUrl = (ad: AppAd, size: AdSize): string | null => ad[`${AD_SIZES[size].field}_url`]
/** 목록에 보일 그림. 큰 배너, 배너, 중간 사각형 순으로 있는 것. */
export const thumbOf = (ad: AppAd): string | null => SIZES.map((size) => bannerUrl(ad, size)).find(Boolean) ?? null
