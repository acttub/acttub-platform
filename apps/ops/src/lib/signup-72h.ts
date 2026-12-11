/**
 * 가입일별 72시간 — 가입한 날(KST)마다 가입자 · 72시간 안 첫 시작 · 시작률 · 72시간 안 첫 완료 · 완료율.
 * 그로스 멘토링 Before 숫자(SOMA-678, 72h 시작 33.8% · 완료 18.8%)와 같은 정의다.
 * - 시작: 가입 뒤 72시간 안에 리딩·코칭·챌린지 중 하나라도 활동 원장(activity_rows)에 생김.
 * - 완료: 그 72시간 안에 시작한 활동 중 하나라도 완료(리딩 completed · 코칭 대화 닫힘 · 챌린지 참여작 남음, activity-completion).
 * - 가입 뒤 72시간이 아직 안 지난 사람이 있는 날은 "관찰 중"이다. 숫자가 더 오를 수 있어 합계에서 뺀다.
 * 버전(version)을 주면 가입할 때 앱 버전(signup_rows.signup_client = app/<버전>)이 같은 사람만 센다. 웹·기록 없는 가입은 빠진다.
 * 팀은 서버가 signup_rows 에서 이미 뺐다. 가입 시각은 시 단위로 저장돼 72시간 끝이 최대 1시간 이르다.
 */
import { buildActivityCompletion } from './activity-completion'

const KST = 9 * 60 * 60 * 1000
const HOUR = 60 * 60 * 1000
export const WINDOW_HOURS = 72
const WINDOW = WINDOW_HOURS * HOUR

const text = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)
const ms = (v: unknown): number => new Date(text(v) ?? '').getTime()
const kstDay = (t: number) => new Date(t + KST).toISOString().slice(0, 10)

export type Signup72hDay = {
  day: string
  signups: number
  started: number
  completed: number
  /** 가입 뒤 72시간이 아직 안 지난 사람 수. 0보다 크면 관찰 중 */
  pending: number
}
export type Signup72hTotal = { days: number; signups: number; started: number; completed: number; from: string | null; to: string | null }
export type Signup72hReport =
  | { status: 'unavailable'; reason: string }
  | { status: 'ready'; rows: Signup72hDay[]; total: Signup72hTotal }

export function deriveSignup72h(core: unknown, options: { from: string; to: string; asOfMs: number; version?: string | null }): Signup72hReport {
  const record = core && typeof core === 'object' ? (core as Record<string, unknown>) : null
  if (!record) return { status: 'unavailable', reason: '운영 DB 데이터를 읽지 못했다' }
  if (!Array.isArray(record.signup_rows)) return { status: 'unavailable', reason: '운영 API가 signup_rows를 주지 않았다' }
  if (!Array.isArray(record.activity_rows)) return { status: 'unavailable', reason: '운영 API가 activity_rows를 주지 않았다' }
  const { from, to, asOfMs } = options
  const client = options.version ? `app/${options.version}` : null
  const isCompleted = buildActivityCompletion(record)

  const activities = new Map<string, Record<string, unknown>[]>()
  for (const raw of record.activity_rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    if (item && actor) activities.set(actor, [...(activities.get(actor) ?? []), item])
  }

  const days = new Map<string, Signup72hDay>()
  const seen = new Set<string>()
  for (const raw of record.signup_rows) {
    const item = raw && typeof raw === 'object' ? (raw as Record<string, unknown>) : null
    const actor = text(item?.actor)
    const signupMs = ms(item?.signup_at)
    if (!item || !actor || Number.isNaN(signupMs) || seen.has(actor) || signupMs > asOfMs) continue
    const day = kstDay(signupMs)
    if (day < from || day > to) continue
    if (client && text(item.signup_client) !== client) continue
    seen.add(actor)

    const end = Math.min(signupMs + WINDOW, asOfMs)
    const within = (activities.get(actor) ?? []).filter((a) => {
      const t = ms(a.created_at)
      return Number.isFinite(t) && t >= signupMs && t <= end
    })
    const row = days.get(day) ?? { day, signups: 0, started: 0, completed: 0, pending: 0 }
    row.signups += 1
    if (within.length) row.started += 1
    if (within.some(isCompleted)) row.completed += 1
    if (signupMs + WINDOW > asOfMs) row.pending += 1
    days.set(day, row)
  }

  const rows = [...days.values()].sort((a, b) => (a.day < b.day ? 1 : -1))
  const done = rows.filter((r) => r.pending === 0)
  const total: Signup72hTotal = {
    days: done.length,
    signups: done.reduce((s, r) => s + r.signups, 0),
    started: done.reduce((s, r) => s + r.started, 0),
    completed: done.reduce((s, r) => s + r.completed, 0),
    from: done.length ? done[done.length - 1].day : null,
    to: done.length ? done[0].day : null,
  }
  return { status: 'ready', rows, total }
}
