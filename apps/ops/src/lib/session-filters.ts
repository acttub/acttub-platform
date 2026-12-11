/**
 * 세션 필터 — /ops/sessions(영상·대화)와 /ops/session-rows(세션 표)가 같은 규칙으로 거른다.
 *
 * 걸 수 있는 것: 사용자 검색(가명 일부·프로필 이름·자문위원 이름·'팀'), 구분(일반 배우 / 자문단 / 팀), 날짜 범위(한국 시각 기준 날짜), 턴 수.
 * 턴 수는 코치 + 배우 합계다(영상·대화 화면의 '턴 N'과 같은 값).
 *
 * 사람은 가명('배우 xxxxxxxx')으로만 구분한다.
 * 자문단 여부는 운영 API advisor-sessions 가 돌려준 가명 집합으로 판정한다 — 그 목록을 못 받으면
 * 자문단/일반 구분은 '모름'이므로 조용히 거르지 않고 화면에 사유를 적는다(applyGroup=false).
 */

export type SessionGroup = 'general' | 'advisor' | 'team'

export type SessionFilters = {
  /** 사용자 검색어(소문자, 앞의 '배우' 뗀 값). 가명 일부·자문위원 이름·'팀'과 부분 일치. 빈 값이면 전체. */
  query: string
  group: SessionGroup | ''
  /** YYYY-MM-DD (한국 시각). 빈 값이면 제한 없음. */
  from: string
  to: string
  minTurns: number | null
  maxTurns: number | null
}

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/

function turnsParam(value: string | null): number | null {
  if (value == null || value.trim() === '') return null
  const parsed = Number(value)
  return Number.isFinite(parsed) && parsed >= 0 ? Math.floor(parsed) : null
}

export function parseSessionFilters(params: URLSearchParams): SessionFilters {
  const groupParam = params.get('group') ?? ''
  const group = groupParam === 'general' || groupParam === 'advisor' || groupParam === 'team' ? groupParam : ''
  const from = params.get('from') ?? ''
  const to = params.get('to') ?? ''
  return {
    query: normalizeQuery(params.get('q') ?? params.get('actor') ?? ''),
    group,
    from: DATE_RE.test(from) ? from : '',
    to: DATE_RE.test(to) ? to : '',
    minTurns: turnsParam(params.get('min_turns')),
    maxTurns: turnsParam(params.get('max_turns')),
  }
}

/** '2c4b74c4', '배우 2c4b74c4' 둘 다 받아 '배우 2c4b74c4' 로 맞춘다. 모양이 다르면 빈 값. */
export function normalizeActor(value: string): string {
  const match = String(value ?? '').trim().toLowerCase().match(/^(?:배우\s*)?([0-9a-f]{8})$/)
  return match ? `배우 ${match[1]}` : ''
}

/** 검색어 정리: 앞뒤 공백·'배우' 접두어를 떼고 소문자로, 40자까지. */
export function normalizeQuery(value: string): string {
  return String(value ?? '').trim().replace(/^배우\s*/, '').trim().toLowerCase().slice(0, 40)
}

/** 검색 대상 글자: 가명 + 프로필 이름 + 자문위원 이름 + 팀 표시. 이름 속 공백은 무시하고 찾는다. */
export function actorSearchText(actor: string, isTeam: boolean, ctx: GroupContext): string {
  const group = groupOf(actor, isTeam, ctx)
  const tag = group === 'advisor' ? ` 자문 ${ctx.advisorActors.get(actor) ?? ''}` : group === 'team' ? ' 팀' : ''
  const name = ctx.actorNames?.get(actor) ?? ''
  return `${actor} ${name} ${name.replace(/\s+/g, '')}${tag}`.toLowerCase()
}

export function matchesActorQuery(actor: string | null, isTeam: boolean, query: string, ctx: GroupContext): boolean {
  if (!query) return true
  if (!actor) return false
  return actorSearchText(actor, isTeam, ctx).includes(query)
}

export function hasSessionFilters(filters: SessionFilters): boolean {
  return Boolean(filters.query || filters.group || filters.from || filters.to
    || filters.minTurns != null || filters.maxTurns != null)
}

const kstDateFormat = new Intl.DateTimeFormat('en-CA', {
  timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit',
})

/** ISO 시각 → 한국 날짜 YYYY-MM-DD. 못 읽으면 빈 값. */
export function kstDate(value: string): string {
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? '' : kstDateFormat.format(parsed)
}

export type GroupContext = {
  /** 자문위원 가명('배우 xxxxxxxx') → 이름. */
  advisorActors: Map<string, string>
  /** 팀 가명('배우 xxxxxxxx'). */
  teamActors: Set<string>
  /** 자문위원 목록을 받았는지. false 면 자문단/일반 구분을 적용하지 않는다. */
  advisorsKnown: boolean
  /** 가명 → 프로필 이름(운영 API actor-names, 볼 때만 받음). 없으면 이름 검색만 빠진다. */
  actorNames?: Map<string, string>
}

export function groupOf(actor: string, isTeam: boolean, ctx: GroupContext): SessionGroup {
  if (isTeam || ctx.teamActors.has(actor)) return 'team'
  if (ctx.advisorActors.has(actor)) return 'advisor'
  return 'general'
}

export type FilterableSession = {
  actor: string | null
  created_at: string
  turns: number
  is_team?: boolean
}

export function matchesSessionFilters(row: FilterableSession, filters: SessionFilters, ctx: GroupContext): boolean {
  const actor = row.actor ?? ''
  if (!matchesActorQuery(row.actor, Boolean(row.is_team), filters.query, ctx)) return false
  if (filters.group) {
    // 가명을 모르는 세션은 어느 구분인지 알 수 없다 — 구분 필터에서는 뺀다.
    if (!actor) return false
    const group = groupOf(actor, Boolean(row.is_team), ctx)
    const groupKnown = filters.group === 'team' || ctx.advisorsKnown
    if (groupKnown && group !== filters.group) return false
    if (!groupKnown && group === 'team') return false
  }
  if (filters.from || filters.to) {
    const day = kstDate(row.created_at)
    if (!day) return false
    if (filters.from && day < filters.from) return false
    if (filters.to && day > filters.to) return false
  }
  if (filters.minTurns != null && row.turns < filters.minTurns) return false
  if (filters.maxTurns != null && row.turns > filters.maxTurns) return false
  return true
}

export type ActorOption = { actor: string; label: string; sessions: number; group: SessionGroup }

/** 사용자 선택 목록. 세션 많은 순, 같으면 가명순. 자문위원은 이름, 팀은 '팀'을 붙인다. */
export function actorOptions(
  rows: { actor: string | null; is_team?: boolean }[],
  ctx: GroupContext,
): ActorOption[] {
  const counts = new Map<string, { sessions: number; team: boolean }>()
  for (const row of rows) {
    if (!row.actor) continue
    const current = counts.get(row.actor) ?? { sessions: 0, team: false }
    current.sessions += 1
    current.team = current.team || Boolean(row.is_team)
    counts.set(row.actor, current)
  }
  return [...counts.entries()]
    .map(([actor, { sessions, team }]) => {
      const group = groupOf(actor, team, ctx)
      const tag = group === 'team' ? ' · 팀' : group === 'advisor' ? ` · 자문 ${ctx.advisorActors.get(actor)}` : ''
      const name = ctx.actorNames?.get(actor)
      return { actor, sessions, group, label: `${actor}${name ? ` · ${name}` : ''}${tag} (${sessions})` }
    })
    .sort((a, b) => b.sessions - a.sessions || a.actor.localeCompare(b.actor))
}

/** 현재 필터를 쿼리 문자열로 되돌린다(더 보기 링크 등에서 필터를 유지). */
export function sessionFilterQuery(filters: SessionFilters): URLSearchParams {
  const params = new URLSearchParams()
  if (filters.query) params.set('q', filters.query)
  if (filters.group) params.set('group', filters.group)
  if (filters.from) params.set('from', filters.from)
  if (filters.to) params.set('to', filters.to)
  if (filters.minTurns != null) params.set('min_turns', String(filters.minTurns))
  if (filters.maxTurns != null) params.set('max_turns', String(filters.maxTurns))
  return params
}
