/** 스냅샷에서 구역과 숫자를 꺼낸다. 여기 있는 것은 순수 함수라 스냅샷 하나로 테스트할 수 있다. */
import { addDays, kstDate, kstHm } from './days'

export type Level = 'good' | 'warn' | 'bad' | 'info'

type Section = { ok: boolean; error?: string | null; data?: any }
export type SnapshotLike = { generated_at: string; sections: Record<string, Section | undefined> }

export function pct(part: number | null | undefined, whole: number | null | undefined): number | null {
  if (typeof part !== 'number' || typeof whole !== 'number' || whole <= 0) return null
  return Math.round((part / whole) * 100)
}

export const num = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

export function dataOf(snapshot: SnapshotLike, name: string): any | null {
  const section = snapshot.sections[name]
  return section?.ok ? section.data ?? null : null
}

/** 코어를 운영 DB 에서 방금 셌는지. 아니면 하루 한 번 뜨는 백업에서 센 옛 숫자다. */
export const isCounted = (core: any): boolean => Boolean(core) && !core.live_error && core.source !== 'backup'

export type SessionRow = {
  practice_session_id: string
  created_at: string
  actor: string
  nth: number
  total: number
  is_team: boolean
  platform: string
  device: string
  signup_at: string
  status: string
  blockage_kind?: string | null
  has_summary?: boolean
  /** 앞 세션의 대화를 이어 간 세션. */
  continued?: boolean
  coach_session_id?: string | null
  coach_status?: string | null
  close_reason?: string | null
  turns_actor?: number | null
  turns_ai?: number | null
}

/** 코어 기준 시각. 백업 덤프면 as_of, 아니면 수집 시각. */
export function coreClock(snapshot: SnapshotLike) {
  const core = dataOf(snapshot, 'core') ?? {}
  const asOf: string = typeof core.as_of === 'string' ? core.as_of : snapshot.generated_at
  const asOfDay = kstDate(asOf) ?? kstDate(snapshot.generated_at)!
  const from = core.source === 'backup' ? 'DB 백업' : core.source === 'live' ? '운영 DB' : 'DB'
  return {
    asOfMs: Date.parse(asOf),
    asOfDay,
    // as_of 가 새벽이면 그날은 몇 시간밖에 안 담겼다 — 하루 단위 지표는 전날까지로 본다.
    basisDay: addDays(asOfDay, -1),
    source: `${from} ${kstHm(asOf)} 기준`,
  }
}

/** 팀을 뺀 코칭 세션. 만든 시각을 못 읽는 줄은 어느 칸에도 못 넣으니 뺀다. */
export function realSessions(snapshot: SnapshotLike): SessionRow[] {
  const rows = dataOf(snapshot, 'core')?.sessions
  return (Array.isArray(rows) ? rows : []).filter((row) => row && !row.is_team && !Number.isNaN(Date.parse(row.created_at)))
}
