// 광고 빈도 상한(SOMA-876) — "N분에 M개까지 · 가입 첫날 K개". 운영 API /v2/admin/ad-settings 의 값을 읽고 바꾼다.
// 순수 함수만 둔다(검사·문구). 네트워크는 app-ads.ts 의 adminCall 이 한다.

export type FrequencySettings = { window_minutes: number; window_cap: number; first_day_cap: number }

export const FREQUENCY_LIMITS = { minutes: { min: 1, max: 1440 }, cap: { min: 0, max: 100 } } as const

const isInt = (value: unknown): value is number => typeof value === 'number' && Number.isInteger(value)

/** 운영 API 응답을 확인한다. 모양이 다르면 null. */
export function parseFrequency(value: unknown): FrequencySettings | null {
  if (!value || typeof value !== 'object') return null
  const row = value as Record<string, unknown>
  if (!isInt(row.window_minutes) || !isInt(row.window_cap) || !isInt(row.first_day_cap)) return null
  return { window_minutes: row.window_minutes, window_cap: row.window_cap, first_day_cap: row.first_day_cap }
}

const inRange = (value: unknown, min: number, max: number): value is number => isInt(value) && value >= min && value <= max

export type FrequencyChecked = { ok: true; body: FrequencySettings } | { ok: false; error: string }

/** 화면에서 보낸 값을 운영 API로 넘기기 전에 검사한다(서버도 같은 범위를 다시 검사한다). */
export function buildFrequencyBody(input: unknown): FrequencyChecked {
  const row = (input && typeof input === 'object' ? input : {}) as Record<string, unknown>
  const { minutes, cap } = FREQUENCY_LIMITS
  if (!inRange(row.window_minutes, minutes.min, minutes.max)) return { ok: false, error: `시간은 ${minutes.min}~${minutes.max}분 사이 정수여야 해요.` }
  if (!inRange(row.window_cap, cap.min, cap.max)) return { ok: false, error: `개수는 ${cap.min}~${cap.max} 사이 정수여야 해요.` }
  if (!inRange(row.first_day_cap, cap.min, cap.max)) return { ok: false, error: `가입 첫날 개수는 ${cap.min}~${cap.max} 사이 정수여야 해요.` }
  return { ok: true, body: { window_minutes: row.window_minutes, window_cap: row.window_cap, first_day_cap: row.first_day_cap } }
}

/** 1440분 → 「24시간」, 90분 → 「90분」처럼 읽기 쉽게. */
export const windowLabel = (minutes: number): string => (minutes >= 60 && minutes % 60 === 0 ? `${minutes / 60}시간` : `${minutes}분`)

/** 카드 한 줄 요약. */
export const frequencyLabel = (settings: FrequencySettings): string =>
  `${windowLabel(settings.window_minutes)}에 ${settings.window_cap}개까지 · 가입 첫날 ${settings.first_day_cap}개`

/** 운영 API에 설정 경로가 아직 없을 때(404) 카드에 보일 안내. */
export const FREQUENCY_PENDING = '서버 반영 전이에요. 빈도 상한이 든 서버가 운영에 올라가면 여기서 바꿀 수 있어요.'
