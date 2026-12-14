/**
 * 앱 안 광고 관리(SOMA-876) — 운영 API `/v2/admin/ads` 를 서버에서만 부른다(토큰은 브라우저로 나가지 않는다).
 *
 * 숫자의 뜻: 노출 = 한 사람이 같은 광고를 한국 날짜 하루에 한 번 본 수(사람·일), 클릭 = 누른 횟수.
 * 둘 다 광고를 만든 뒤 합계이고, 날짜는 모두 한국(KST) 기준이다. AdMob(NETWORK) 노출·클릭은 여기 없다(AdMob 보고서).
 */
import { env } from './env'

export type AdSize = 'LARGE_BANNER' | 'BANNER' | 'MEDIUM_RECTANGLE'
export const AD_SIZES: Record<AdSize, { width: number; height: number; label: string; field: 'image_large_banner' | 'image_banner' | 'image_medium_rectangle' }> = {
  LARGE_BANNER: { width: 320, height: 100, label: '큰 배너 320×100', field: 'image_large_banner' },
  BANNER: { width: 320, height: 50, label: '배너 320×50', field: 'image_banner' },
  MEDIUM_RECTANGLE: { width: 300, height: 250, label: '중간 사각형 300×250', field: 'image_medium_rectangle' },
}
export const AD_SIZE_ORDER: AdSize[] = ['LARGE_BANNER', 'BANNER', 'MEDIUM_RECTANGLE']
export const IMAGE_FIELDS = AD_SIZE_ORDER.map((size) => AD_SIZES[size].field)
export const MAX_IMAGE_BYTES = 2 * 1024 * 1024
export const IMAGE_TYPES = ['image/png', 'image/jpeg', 'image/webp'] as const

/** 서버 AdSlot 과 같은 키. 학원·극단 등 직접 광고를 붙일 수 있는 칸 전체. */
export const AD_SLOTS: { key: string; label: string; size: AdSize; phase: '둘러보기' | '연습 중' | '게시판(예약)' }[] = [
  { key: 'auditions_top', label: '오디션 목록 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'admissions_top', label: '입시 목록 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'admission_detail_top', label: '입시 상세 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'reading_tab_top', label: '리딩 탭 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'challenges_tab_top', label: '챌린지 탭 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'challenge_detail_top', label: '챌린지 상세 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'archive_top', label: '보관함 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'saved_videos_top', label: '저장한 영상 위', size: 'LARGE_BANNER', phase: '둘러보기' },
  { key: 'home_top', label: '홈 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'profile_top', label: '프로필 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'settings_top', label: '설정 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'analyzing_top', label: '분석 화면 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'report_top', label: '리포트 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'notifications_top', label: '알림 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'line_search_top', label: '대사 검색 위', size: 'BANNER', phase: '둘러보기' },
  { key: 'analyzing_wait', label: '분석 기다리는 중', size: 'MEDIUM_RECTANGLE', phase: '연습 중' },
  { key: 'voice_prepare_wait', label: '목소리 준비 기다리는 중', size: 'MEDIUM_RECTANGLE', phase: '연습 중' },
  { key: 'upload_wait', label: '업로드 기다리는 중', size: 'LARGE_BANNER', phase: '연습 중' },
  { key: 'script_parse_wait', label: '대본 읽는 중', size: 'LARGE_BANNER', phase: '연습 중' },
  { key: 'coaching_done', label: '코칭 끝난 뒤', size: 'LARGE_BANNER', phase: '연습 중' },
  { key: 'challenge_upload_done', label: '챌린지 올린 뒤', size: 'LARGE_BANNER', phase: '연습 중' },
  { key: 'community_list_top', label: '게시판 목록 위', size: 'LARGE_BANNER', phase: '게시판(예약)' },
  { key: 'community_post_top', label: '게시판 글 위', size: 'BANNER', phase: '게시판(예약)' },
]
const SLOT_KEYS = new Set(AD_SLOTS.map((slot) => slot.key))
export const slotSize = (key: string): AdSize | null => AD_SLOTS.find((slot) => slot.key === key)?.size ?? null
export const slotLabel = (key: string): string => AD_SLOTS.find((slot) => slot.key === key)?.label ?? key

export type AdStatus = 'active' | 'paused' | 'ended'
export type AdKind = 'direct' | 'house'
export const STATUS_LABEL: Record<AdStatus, string> = { active: '진행 중', paused: '멈춤', ended: '종료' }
export const KIND_LABEL: Record<AdKind, string> = { direct: '직접', house: '우리 앱' }
export const AUDIENCE_LABEL: Record<string, string> = { all: '모두', free: '무료 사용자', pro: 'Pro' }

export type AppAd = {
  id: string
  kind: AdKind
  status: AdStatus
  slots: string[]
  audience: 'all' | 'free' | 'pro'
  priority: number
  /** 우리 앱 광고(house)의 노출 비율 0~100 %. 나머지는 AdMob. 직접 광고는 쓰지 않는다. 응답에 없으면 50 */
  share_percent: number
  advertiser_name: string | null
  headline: string | null
  body: string | null
  image_large_banner: string | null
  image_banner: string | null
  image_medium_rectangle: string | null
  image_large_banner_url: string | null
  image_banner_url: string | null
  image_medium_rectangle_url: string | null
  link_url: string | null
  app_path: string | null
  starts_at: string | null
  ends_at: string | null
  created_at: string
  updated_at: string
  impressions: number
  clicks: number
}
export type AdStatsDay = { day: string; impressions: number; clicks: number }
export type AdStatsPeriod = { from: string; to: string; days: AdStatsDay[]; impressions: number; clicks: number }

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const DATE = /^\d{4}-\d{2}-\d{2}$/
export const isAdId = (value: unknown): value is string => typeof value === 'string' && UUID.test(value)
export const isDate = (value: unknown): value is string => {
  if (typeof value !== 'string' || !DATE.test(value)) return false
  const parsed = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value
}

// ─── 한국 날짜 ────────────────────────────────────────────────────────

const DAY_MS = 24 * 60 * 60 * 1000
const KST_MS = 9 * 60 * 60 * 1000
/** 한국 날짜 YYYY-MM-DD. */
export const kstDate = (at: Date | string | number): string => new Date(new Date(at).getTime() + KST_MS).toISOString().slice(0, 10)
export const kstToday = (now = Date.now()): string => kstDate(now)
export const addDays = (date: string, days: number): string => new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY_MS).toISOString().slice(0, 10)
/** 시작일: 그날 00:00(한국). */
export const startOfKstDay = (date: string): string => new Date(Date.parse(`${date}T00:00:00Z`) - KST_MS).toISOString()
/** 종료일은 그날 24시까지 포함 → 다음날 00:00(한국)을 끝 시각으로 저장한다. */
export const endOfKstDay = (date: string): string => startOfKstDay(addDays(date, 1))
export const startsAtToDate = (iso: string | null): string | null => (iso ? kstDate(iso) : null)
export const endsAtToDate = (iso: string | null): string | null => (iso ? kstDate(Date.parse(iso) - 1) : null)
export const periodLabel = (ad: Pick<AppAd, 'starts_at' | 'ends_at'>): string => {
  const from = startsAtToDate(ad.starts_at)
  const to = endsAtToDate(ad.ends_at)
  if (!from && !to) return '기간 제한 없음'
  return `${from ?? '처음'} ~ ${to ?? '제한 없음'}`
}

// ─── 응답 읽기 ────────────────────────────────────────────────────────

const text = (value: unknown): string | null => (typeof value === 'string' ? value : null)
const whole = (value: unknown): number => (Number.isFinite(value) && Number(value) >= 0 ? Math.trunc(Number(value)) : 0)

export const DEFAULT_SHARE_PERCENT = 50
/** 비율을 비웠을 때 — 직접 광고는 칸을 다 쓰고(100), 우리 앱 광고는 AdMob 과 반씩(50). 서버와 같다. */
export const defaultShare = (kind: unknown): number => (kind === 'direct' ? 100 : DEFAULT_SHARE_PERCENT)
/** 응답의 노출 비율. 없거나 0~100 정수가 아니면 50(서버 기본값)으로 본다. */
export const parseShare = (value: unknown): number =>
  typeof value === 'number' && Number.isInteger(value) && value >= 0 && value <= 100 ? value : DEFAULT_SHARE_PERCENT
/** 「Pro 홍보 50% · AdMob 50%」. 100% 면 AdMob 이 안 섞이므로 표기하지 않는다(빈 문자열). */
export const shareLabel = (share: number): string => (share >= 100 ? '' : `Pro 홍보 ${share}% · AdMob ${100 - share}%`)

export function parseAd(value: unknown): AppAd | null {
  if (!value || typeof value !== 'object') return null
  const row = value as Record<string, unknown>
  if (!isAdId(row.id) || (row.kind !== 'direct' && row.kind !== 'house')) return null
  if (row.status !== 'active' && row.status !== 'paused' && row.status !== 'ended') return null
  const audience = row.audience === 'free' || row.audience === 'pro' ? row.audience : 'all'
  return {
    id: row.id.toLowerCase(),
    kind: row.kind,
    status: row.status,
    slots: Array.isArray(row.slots) ? row.slots.filter((slot): slot is string => typeof slot === 'string') : [],
    audience,
    priority: whole(row.priority),
    share_percent: parseShare(row.share_percent),
    advertiser_name: text(row.advertiser_name),
    headline: text(row.headline),
    body: text(row.body),
    image_large_banner: text(row.image_large_banner),
    image_banner: text(row.image_banner),
    image_medium_rectangle: text(row.image_medium_rectangle),
    image_large_banner_url: text(row.image_large_banner_url),
    image_banner_url: text(row.image_banner_url),
    image_medium_rectangle_url: text(row.image_medium_rectangle_url),
    link_url: text(row.link_url),
    app_path: text(row.app_path),
    starts_at: text(row.starts_at),
    ends_at: text(row.ends_at),
    created_at: text(row.created_at) ?? '',
    updated_at: text(row.updated_at) ?? '',
    impressions: whole(row.impressions),
    clicks: whole(row.clicks),
  }
}

export function parseAdList(value: unknown): AppAd[] | null {
  if (!value || typeof value !== 'object' || !Array.isArray((value as { ads?: unknown }).ads)) return null
  const rows = (value as { ads: unknown[] }).ads.map(parseAd)
  return rows.some((row) => row === null) ? null : (rows as AppAd[])
}

export function parseStats(value: unknown): AdStatsPeriod | null {
  if (!value || typeof value !== 'object') return null
  const row = value as Record<string, unknown>
  if (!isDate(row.from) || !isDate(row.to) || !Array.isArray(row.days)) return null
  const days: AdStatsDay[] = []
  for (const day of row.days) {
    const item = day as Record<string, unknown>
    if (!item || !isDate(item.day)) return null
    days.push({ day: item.day, impressions: whole(item.impressions), clicks: whole(item.clicks) })
  }
  return { from: row.from, to: row.to, days, impressions: whole(row.impressions), clicks: whole(row.clicks) }
}

/** 클릭률(%) — 노출이 0이면 null. */
export const clickRate = (impressions: number, clicks: number): string | null =>
  impressions > 0 ? `${((clicks / impressions) * 100).toFixed(1)}%` : null

// ─── 입력 검사(서버) ──────────────────────────────────────────────────

export type AdInput = {
  kind: AdKind
  status?: AdStatus
  slots: string[]
  audience: 'all' | 'free' | 'pro'
  priority: number
  /** 칸에서 이 광고가 나갈 비율 0~100. 비우면 우리 앱 50 · 직접 100. 직접 → 우리 앱 → AdMob 순서로 쌓인다 */
  share_percent?: number
  advertiser_name: string | null
  headline: string | null
  body: string | null
  image_large_banner: string | null
  image_banner: string | null
  image_medium_rectangle: string | null
  link_url: string | null
  app_path: string | null
  /** 한국 날짜 YYYY-MM-DD (종료일은 그날까지 포함) */
  start_date: string | null
  end_date: string | null
}
type Checked = { ok: true; body: Record<string, unknown> } | { ok: false; error: string }

const trimmed = (value: unknown): string | null => (typeof value === 'string' && value.trim() ? value.trim() : null)
export const isHttpLink = (value: string | null): boolean => !!value && value.length <= 2000 && /^https?:\/\/[^\s/$.?#][^\s]*$/i.test(value)
const IMAGE_REF = /^(?:ads\/(?:large_banner|banner|medium_rectangle)\/[0-9a-f-]{36}\.(?:png|jpg|webp)|https?:\/\/\S+)$/i

/** 폼 값 → 운영 API 본문. 서버 규칙을 먼저 한 번 걸러 읽기 쉬운 문구로 알린다(최종 검사는 API). */
export function buildAdBody(input: unknown): Checked {
  if (!input || typeof input !== 'object') return { ok: false, error: '광고 값이 없습니다.' }
  const raw = input as Record<string, unknown>
  const kind = raw.kind
  if (kind !== 'direct' && kind !== 'house') return { ok: false, error: '종류는 직접 또는 우리 앱이어야 합니다.' }
  const audience = raw.audience === 'free' || raw.audience === 'pro' ? raw.audience : 'all'
  const slots = Array.isArray(raw.slots) ? [...new Set(raw.slots.filter((slot): slot is string => typeof slot === 'string'))] : []
  if (slots.some((slot) => !SLOT_KEYS.has(slot))) return { ok: false, error: '알 수 없는 칸이 있습니다.' }
  const priority = Number(raw.priority ?? 0)
  if (!Number.isInteger(priority) || priority < 0 || priority > 1000) return { ok: false, error: '우선순위는 0~1000 사이 정수입니다.' }
  const share = raw.share_percent === undefined || raw.share_percent === null || raw.share_percent === '' ? defaultShare(kind) : Number(raw.share_percent)
  if (!Number.isInteger(share) || share < 0 || share > 100) return { ok: false, error: '노출 비율은 0~100 사이 정수입니다.' }
  const startDate = trimmed(raw.start_date)
  const endDate = trimmed(raw.end_date)
  if ((startDate && !isDate(startDate)) || (endDate && !isDate(endDate))) return { ok: false, error: '날짜는 YYYY-MM-DD 형식입니다.' }
  if (startDate && endDate && endDate < startDate) return { ok: false, error: '종료일이 시작일보다 앞입니다.' }
  const images: Record<string, string | null> = {}
  for (const field of IMAGE_FIELDS) {
    const value = trimmed(raw[field])
    if (value && !IMAGE_REF.test(value)) return { ok: false, error: '이미지는 올린 파일이어야 합니다.' }
    images[field] = value
  }
  const advertiser = trimmed(raw.advertiser_name)
  const link = trimmed(raw.link_url)
  const appPath = trimmed(raw.app_path)
  const headline = trimmed(raw.headline)
  if (kind === 'direct') {
    if (!advertiser) return { ok: false, error: '광고주 이름을 적어 주세요.' }
    if (!isHttpLink(link)) return { ok: false, error: '링크는 http:// 또는 https:// 로 시작해야 합니다.' }
    for (const slot of slots) {
      const size = slotSize(slot)!
      if (!images[AD_SIZES[size].field]) return { ok: false, error: `${slotLabel(slot)} 칸에는 ${AD_SIZES[size].label} 이미지가 필요합니다.` }
    }
  } else {
    if (!appPath || !appPath.startsWith('/')) return { ok: false, error: '앱 안 경로는 / 로 시작해야 합니다. 예: /pro' }
    if (!headline && !IMAGE_FIELDS.some((field) => images[field])) return { ok: false, error: '이미지나 문구(제목) 중 하나는 필요합니다.' }
  }
  const body: Record<string, unknown> = {
    kind,
    slots,
    audience,
    priority,
    advertiser_name: advertiser,
    headline,
    body: trimmed(raw.body),
    link_url: kind === 'direct' ? link : null,
    app_path: kind === 'house' ? appPath : null,
    starts_at: startDate ? startOfKstDay(startDate) : null,
    ends_at: endDate ? endOfKstDay(endDate) : null,
    share_percent: share,
    ...images,
  }
  if (raw.status === 'active' || raw.status === 'paused' || raw.status === 'ended') body.status = raw.status
  return { ok: true, body }
}

// ─── 이미지 크기 읽기(서버) ───────────────────────────────────────────

/** PNG·JPEG·WebP 파일 머리에서 가로·세로를 읽는다. 못 읽으면 null. */
export function imageSize(bytes: Uint8Array, type: string): { width: number; height: number } | null {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
  const u16 = (at: number, little = false) => (at + 2 <= bytes.length ? view.getUint16(at, little) : -1)
  if (type === 'image/png') {
    if (bytes.length < 24 || view.getUint32(0) !== 0x89504e47 || view.getUint32(12) !== 0x49484452) return null
    return { width: view.getUint32(16), height: view.getUint32(20) }
  }
  if (type === 'image/jpeg') {
    if (u16(0) !== 0xffd8) return null
    let at = 2
    while (at + 4 <= bytes.length) {
      if (bytes[at] !== 0xff) return null
      const marker = bytes[at + 1]
      if (marker === 0xff) { at += 1; continue }
      if (marker === 0xd8 || (marker >= 0xd0 && marker <= 0xd7) || marker === 0x01) { at += 2; continue }
      const length = u16(at + 2)
      if (length < 2) return null
      const isFrame = marker >= 0xc0 && marker <= 0xcf && ![0xc4, 0xc8, 0xcc].includes(marker)
      if (isFrame) return at + 9 <= bytes.length ? { height: u16(at + 5), width: u16(at + 7) } : null
      at += 2 + length
    }
    return null
  }
  if (type === 'image/webp') {
    const tag = (at: number) => String.fromCharCode(...bytes.slice(at, at + 4))
    if (bytes.length < 30 || tag(0) !== 'RIFF' || tag(8) !== 'WEBP') return null
    const chunk = tag(12)
    if (chunk === 'VP8 ') return { width: u16(26, true) & 0x3fff, height: u16(28, true) & 0x3fff }
    if (chunk === 'VP8L') {
      const bits = view.getUint32(21, true)
      return { width: (bits & 0x3fff) + 1, height: ((bits >> 14) & 0x3fff) + 1 }
    }
    if (chunk === 'VP8X') {
      const w = bytes[24] | (bytes[25] << 8) | (bytes[26] << 16)
      const h = bytes[27] | (bytes[28] << 8) | (bytes[29] << 16)
      return { width: w + 1, height: h + 1 }
    }
  }
  return null
}

/** 규격 그대로이거나 같은 비율의 2~4배. */
export function fitsSize(size: AdSize, width: number, height: number): boolean {
  const spec = AD_SIZES[size]
  return [1, 2, 3, 4].some((scale) => width === spec.width * scale && height === spec.height * scale)
}

// ─── 운영 API 호출(서버) ──────────────────────────────────────────────

const API_BASE = 'https://acttub.com/v2/admin'
const TIMEOUT_MS = 15_000
export class AppAdError extends Error {
  constructor(message: string, readonly status = 502, readonly upstream?: number) { super(message) }
}

function describe(status: number, body: unknown): string {
  const detail = body && typeof body === 'object' ? (body as { detail?: unknown }).detail : null
  if (status === 401) return '운영 API 인증에 실패했습니다.'
  if (status === 404) return typeof detail === 'string' && detail === 'ad_not_found' ? '광고를 찾을 수 없습니다.' : '운영 API에 광고 경로가 아직 없습니다. 서버 배포 전일 수 있습니다.'
  if (status === 413) return '이미지가 2MB를 넘습니다.'
  if (status === 415) return '이미지는 PNG·JPEG·WebP만 올릴 수 있습니다.'
  if (status === 422 && Array.isArray(detail)) {
    const first = detail[0] as { loc?: unknown[]; msg?: string } | undefined
    const field = Array.isArray(first?.loc) ? String(first!.loc[first!.loc.length - 1]) : ''
    return `입력을 확인해 주세요${field ? ` (${field})` : ''}: ${String(first?.msg ?? '').replace(/^Value error, /, '')}`
  }
  return `운영 API 오류 (${status})`
}

export async function adminCall(
  path: string,
  init: { method?: string; body?: unknown; query?: Record<string, string> } = {},
  request: typeof fetch = fetch,
  token = env('ACTTUB_ADMIN_TOKEN'),
): Promise<unknown> {
  if (!token) throw new AppAdError('광고 관리용 서버 인증 설정이 없습니다.', 500)
  const url = new URL(`${API_BASE}${path}`)
  for (const [key, value] of Object.entries(init.query ?? {})) url.searchParams.set(key, value)
  let response: Response
  try {
    response = await request(url, {
      method: init.method ?? 'GET',
      headers: { Authorization: `Bearer ${token}`, ...(init.body === undefined ? {} : { 'Content-Type': 'application/json' }) },
      body: init.body === undefined ? undefined : JSON.stringify(init.body),
      signal: AbortSignal.timeout(TIMEOUT_MS),
      cache: 'no-store',
    })
  } catch {
    throw new AppAdError('운영 API에 연결하지 못했습니다.')
  }
  const payload = await response.json().catch(() => null)
  if (!response.ok) throw new AppAdError(describe(response.status, payload), response.status === 422 ? 422 : 502, response.status)
  return payload
}

export async function readAppAds(request: typeof fetch = fetch, token?: string): Promise<AppAd[]> {
  const list = parseAdList(await adminCall('/ads', {}, request, token ?? env('ACTTUB_ADMIN_TOKEN')))
  if (!list) throw new AppAdError('운영 API 응답 형식이 달라졌습니다.')
  return list
}

/**
 * 칸마다 지금 앱에 뜨는 광고를 서버 AdPicker 와 같은 규칙으로 계산한다(화면 「지금 앱에 뜨는 광고」).
 * - 진행 중이고 기간 안이며 그 칸을 고른 광고만 후보
 * - 직접 광고는 칸 규격 이미지가 있어야 하고, 있으면 모두에게 우선한다
 * - 우리 앱 광고는 앱 안 경로가 있고 칸 규격 이미지나 제목이 있어야 하며, 대상(모두·무료·Pro)이 맞아야 한다
 * - 같은 단계에서는 우선순위가 가장 높은 것끼리 사람·날마다 번갈아 뜬다
 * - 아무것도 없으면 AdMob
 * 앱 쪽 조건(첫 연습 전에는 광고 없음, 연습 중 칸은 Pro 에게 안 뜸)은 서버와 같게 반영한다.
 */
export type SlotShowing = {
  kind: 'direct' | 'house' | 'admob' | 'none'
  ads: AppAd[]
  /** house 일 때만: 우리 앱 광고가 나가는 비율 %. 번갈아 뜨는 광고끼리 비율이 다르면 평균 */
  share?: number
  /** direct 가 100% 미만일 때: 「ACTI 20% · Pro 홍보 30% · AdMob 50%」 */
  mix?: string
}

/** 번갈아 뜨는 우리 앱 광고들의 노출 비율(같으면 그 값, 다르면 반올림 평균). */
export const houseShare = (ads: AppAd[]): number =>
  ads.length ? Math.round(ads.reduce((sum, ad) => sum + parseShare(ad.share_percent), 0) / ads.length) : DEFAULT_SHARE_PERCENT

const inPeriod = (ad: AppAd, now: number): boolean =>
  (!ad.starts_at || Date.parse(ad.starts_at) <= now) && (!ad.ends_at || now < Date.parse(ad.ends_at))

const topPriority = (ads: AppAd[]): AppAd[] => {
  const top = Math.max(...ads.map((ad) => ad.priority))
  return ads.filter((ad) => ad.priority === top)
}

export function showingFor(slotKey: string, ads: AppAd[], viewer: 'free' | 'pro', now = Date.now()): SlotShowing {
  const slot = AD_SLOTS.find((item) => item.key === slotKey)
  if (!slot) return { kind: 'none', ads: [] }
  if (slot.phase === '연습 중' && viewer === 'pro') return { kind: 'none', ads: [] }
  const field = AD_SIZES[slot.size].field
  const live = ads.filter((ad) => ad.status === 'active' && inPeriod(ad, now) && ad.slots.includes(slotKey))
  const direct = live.filter((ad) => ad.kind === 'direct' && ad[field])
  const house = live.filter((ad) => ad.kind === 'house' && (ad.audience === 'all' || ad.audience === viewer)
    && !!ad.app_path?.startsWith('/') && (!!ad[field] || !!ad.headline?.trim()))
  if (direct.length) {
    // 서버와 같이 직접 → 우리 앱 → AdMob 순서로 비율을 쌓는다. 직접이 100% 면 나머지는 안 나간다.
    const top = topPriority(direct)
    const d = houseShare(top)
    if (d >= 100) return { kind: 'direct', ads: top }
    const topHouse = house.length ? topPriority(house) : []
    const h = topHouse.length ? Math.min(houseShare(topHouse), 100 - d) : 0
    const name = top[0].advertiser_name || '직접 광고'
    const houseName = topHouse.length ? (topHouse[0].advertiser_name || topHouse[0].headline || '우리 앱') : ''
    const mix = [`${name} ${d}%`, ...(topHouse.length ? [`${houseName} ${h}%`] : []), `AdMob ${100 - d - h}%`].join(' · ')
    return { kind: 'direct', ads: top, mix }
  }
  if (house.length) {
    const top = topPriority(house)
    return { kind: 'house', ads: top, share: houseShare(top) }
  }
  return { kind: 'admob', ads: [] }
}
