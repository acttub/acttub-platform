/**
 * `sections.play` — Play Console 통계 버킷(스토어 등록정보 방문→설치, 일별 설치·삭제)을 화면 모델로 바꾼다.
 *
 * 숫자는 수집기(볼트 도구/ops-snapshot.py 의 collect_play)가 넣는다. Play 보고서는 하루 한 번
 * 올라오고 며칠 늦어서, 7일·28일 창은 오늘이 아니라 각 보고서의 마지막 날짜로 끝난다.
 * 구역이 없거나 필드가 빠져도 화면이 죽지 않게 기본값을 채운다.
 */
import type { Section } from './ops-data'

export type PlayView = {
  ok: boolean
  error: string | null
  fetchedAt: string | null
  note: string | null
  store: {
    latestDate: string | null
    d7: { visitors: number | null; acquisitions: number | null; conversion: number | null }
    d28: { visitors: number | null; acquisitions: number | null; conversion: number | null }
    days: Array<{ date: string; visitors: number; acquisitions: number }>
    sources: Array<{ source: string; searchTerm: string; visitors: number; acquisitions: number }>
  }
  installs: {
    latestDate: string | null
    d7: { installs: number | null; uninstalls: number | null }
    d28: { installs: number | null; uninstalls: number | null }
    activeDevices: number | null
  }
}

const num = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null)
const str = (value: unknown): string | null => (typeof value === 'string' && value ? value : null)
const arr = (value: unknown): any[] => (Array.isArray(value) ? value : [])

const storeTotals = (row: any) => ({
  visitors: num(row?.visitors),
  acquisitions: num(row?.acquisitions),
  conversion: num(row?.conversion),
})
const installTotals = (row: any) => ({ installs: num(row?.installs), uninstalls: num(row?.uninstalls) })

export function derivePlay(section: Section | undefined | null): PlayView {
  const data = section?.ok && section.data && typeof section.data === 'object' ? section.data : null
  const empty: PlayView = {
    ok: false,
    error: section ? (section.error ?? '수집 안 함') : '수집기가 아직 이 구역을 보내지 않는다',
    fetchedAt: null,
    note: null,
    store: { latestDate: null, d7: storeTotals(null), d28: storeTotals(null), days: [], sources: [] },
    installs: { latestDate: null, d7: installTotals(null), d28: installTotals(null), activeDevices: null },
  }
  if (!data) return empty

  return {
    ok: true,
    error: null,
    fetchedAt: str(data.fetched_at),
    note: str(data.note),
    store: {
      latestDate: str(data.store?.latest_date),
      d7: storeTotals(data.store?.d7),
      d28: storeTotals(data.store?.d28),
      days: arr(data.store?.days)
        .filter((row) => typeof row?.date === 'string')
        .map((row) => ({ date: row.date, visitors: num(row.visitors) ?? 0, acquisitions: num(row.acquisitions) ?? 0 })),
      sources: arr(data.store?.sources_28d).map((row) => ({
        source: String(row?.source ?? 'Other'),
        searchTerm: String(row?.search_term ?? 'Other'),
        visitors: num(row?.visitors) ?? 0,
        acquisitions: num(row?.acquisitions) ?? 0,
      })),
    },
    installs: {
      latestDate: str(data.installs?.latest_date),
      d7: installTotals(data.installs?.d7),
      d28: installTotals(data.installs?.d28),
      activeDevices: num(data.installs?.active_devices),
    },
  }
}
