/**
 * `sections.app` — Firebase 앱(GA4 앱 속성) 구역을 화면 모델로 바꾼다. (SOMA-419)
 *
 * 숫자는 수집기가 GA4 Data API 로 읽어 스냅샷에 넣는다. 스키마의 정본은
 * `collector/app_section.py` 의 머리말이다. 여기서는 그 JSON 을 **안전하게** 읽기만
 * 한다 — 구역이 없거나 필드가 빠져도 화면이 500 으로 죽지 않게 기본값을 채운다.
 */
import type { Section } from './ops-data'

export type AppRate = {
  start: number | null
  complete: number | null
  failed: number | null
  completeRate: number | null
  failedRate: number | null
}

export type AppView = {
  ok: boolean
  error: string | null
  fetchedAt: string | null
  timezone: string
  realtimeUsers: number | null
  active: { today: number | null; d7: number | null; d28: number | null }
  days: Array<{ date: string; users: number }>
  installs: {
    first_open_7d: number | null
    app_remove_7d: number | null
    first_open_28d: number | null
    app_remove_28d: number | null
  }
  platforms: Array<{ platform: string; active_7d: number | null; new_7d: number | null; sessions_7d: number | null }>
  versions: Array<{ version: string; users_7d: number | null }>
  events: Array<{ event: string; today: number | null; d7: number | null }>
  analysis: {
    today: AppRate
    d7: AppRate
    days: Array<{ date: string; start: number; complete: number; failed: number }>
  }
  screens: Array<{ screen: string; label: string; views_7d: number | null; users_7d: number | null }>
}

const num = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null)
const arr = (value: unknown): any[] => (Array.isArray(value) ? value : [])

/** 시작 대비 완료·실패 비율(%). 시작이 0 이면 비율을 만들지 않는다 — 0/0 을 100% 로 읽지 않게. */
export function analysisRate(input: { start?: unknown; complete?: unknown; failed?: unknown } | null | undefined): AppRate {
  const start = num(input?.start)
  const complete = num(input?.complete)
  const failed = num(input?.failed)
  const rate = (part: number | null) =>
    start && start > 0 && part != null ? Math.round((part / start) * 100) : null
  return { start, complete, failed, completeRate: rate(complete), failedRate: rate(failed) }
}

/** GA4 가 주는 속성 시간대 이름을 사람이 읽는 표시로. Firebase 기본 속성은 `Etc/GMT-9`(= UTC+9) 로 온다. */
export function timezoneLabel(name: unknown): string {
  if (typeof name !== 'string' || !name) return '속성 시간대'
  if (name === 'Asia/Seoul' || name === 'Etc/GMT-9') return 'KST'
  return name
}

/** `(not set)` 은 GA4 가 화면 이름을 못 받은 조회다 — 앱의 자동 screen_view 가 대부분이다. */
function screenLabel(screen: unknown): string {
  const text = typeof screen === 'string' ? screen : ''
  if (!text || text === '(not set)') return '이름 없음'
  return text
}

export function deriveApp(section: Section | undefined | null): AppView {
  const data = section?.ok && section.data && typeof section.data === 'object' ? section.data : null
  const empty: AppView = {
    ok: false,
    error: section ? (section.error ?? '수집 안 함') : '수집기가 아직 이 구역을 보내지 않는다',
    fetchedAt: null,
    timezone: '속성 시간대',
    realtimeUsers: null,
    active: { today: null, d7: null, d28: null },
    days: [],
    installs: { first_open_7d: null, app_remove_7d: null, first_open_28d: null, app_remove_28d: null },
    platforms: [],
    versions: [],
    events: [],
    analysis: { today: analysisRate(null), d7: analysisRate(null), days: [] },
    screens: [],
  }
  if (!data) return empty

  return {
    ok: true,
    error: null,
    fetchedAt: typeof data.fetched_at === 'string' ? data.fetched_at : null,
    timezone: timezoneLabel(data.timezone),
    realtimeUsers: num(data.realtime?.active_users),
    active: { today: num(data.active?.today), d7: num(data.active?.d7), d28: num(data.active?.d28) },
    days: arr(data.active?.days)
      .filter((row) => typeof row?.date === 'string')
      .map((row) => ({ date: row.date, users: num(row.users) ?? 0 })),
    installs: {
      first_open_7d: num(data.installs?.first_open_7d),
      app_remove_7d: num(data.installs?.app_remove_7d),
      first_open_28d: num(data.installs?.first_open_28d),
      app_remove_28d: num(data.installs?.app_remove_28d),
    },
    platforms: arr(data.platforms).map((row) => ({
      platform: String(row?.platform ?? '—'),
      active_7d: num(row?.active_7d),
      new_7d: num(row?.new_7d),
      sessions_7d: num(row?.sessions_7d),
    })),
    versions: arr(data.versions).map((row) => ({ version: String(row?.version ?? '—'), users_7d: num(row?.users_7d) })),
    events: arr(data.events).map((row) => ({ event: String(row?.event ?? '—'), today: num(row?.today), d7: num(row?.d7) })),
    analysis: {
      today: analysisRate(data.analysis?.today),
      d7: analysisRate(data.analysis?.d7),
      days: arr(data.analysis?.days)
        .filter((row) => typeof row?.date === 'string')
        .map((row) => ({
          date: row.date,
          start: num(row.start) ?? 0,
          complete: num(row.complete) ?? 0,
          failed: num(row.failed) ?? 0,
        })),
    },
    screens: arr(data.screens).map((row) => ({
      screen: String(row?.screen ?? ''),
      label: screenLabel(row?.screen),
      views_7d: num(row?.views_7d),
      users_7d: num(row?.users_7d),
    })),
  }
}
