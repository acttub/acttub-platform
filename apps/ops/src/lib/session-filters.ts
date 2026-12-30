/**
 * 세션 거르기. /ops/sessions(영상·대화)와 /ops/session-rows(세션 표)가 같은 규칙을 쓴다.
 * 사람은 가명(「배우 xxxxxxxx」)으로만 구분한다. 턴은 코치와 배우를 합친 수, 날짜는 한국 날짜다.
 */
import { kstDate } from './days'
import { pick } from './format'
import type { People } from './people'

export const GROUPS = { '': '전체', general: '일반 배우', advisor: '자문단', team: '팀' }

const dateOf = (value: string | null) => (/^\d{4}-\d{2}-\d{2}$/.test(value ?? '') ? value! : '')
const turnsOf = (value: string | null) => {
  const turns = Number(value?.trim() || NaN)
  return Number.isFinite(turns) && turns >= 0 ? Math.floor(turns) : null
}

export const parseSessionFilters = (params: URLSearchParams) => ({
  /** 가명 일부, 이름, 자문위원 이름, 「자문」, 「팀」과 맞춰 볼 소문자 검색어. 예전 주소의 actor 도 받는다. */
  query: (params.get('q') ?? params.get('actor') ?? '').trim().replace(/^배우\s*/, '').toLowerCase().slice(0, 40),
  group: pick(params, 'group', GROUPS, ''),
  from: dateOf(params.get('from')),
  to: dateOf(params.get('to')),
  minTurns: turnsOf(params.get('min_turns')),
  maxTurns: turnsOf(params.get('max_turns')),
})
export type SessionFilters = ReturnType<typeof parseSessionFilters>
export const hasSessionFilters = (filters: SessionFilters): boolean => Object.values(filters).some((value) => value !== '' && value !== null)

type Person = { actor: string | null; is_team?: boolean }

function groupOf({ actor, is_team }: Person, people: People) {
  if (is_team || people.teamActors.has(actor!)) return 'team'
  return people.advisorActors.has(actor!) ? 'advisor' : 'general'
}
function wordsOf(row: Person, people: People) {
  const tag = { team: '팀', advisor: `자문 ${people.advisorActors.get(row.actor!)}`, general: '' }[groupOf(row, people)]
  return [row.actor!, people.actorNames?.get(row.actor!) ?? '', tag]
}

/** 이름 속 공백은 무시하고 찾는다. */
export function matchesQuery(row: Person, query: string, people: People): boolean {
  if (!query) return true
  const words = row.actor ? wordsOf(row, people) : []
  return [...words, words[1]?.replace(/\s+/g, '')].join(' ').toLowerCase().includes(query)
}

export function matchesSessionFilters(row: Person & { created_at: string; turns: number }, filters: SessionFilters, people: People): boolean {
  if (!matchesQuery(row, filters.query, people)) return false
  if (filters.group) {
    // 자문위원 목록을 못 받았으면 자문단과 일반을 가르지 않고 팀만 가른다. 가명을 모르는 세션은 어느 구분도 아니다.
    const group = groupOf(row, people)
    const known = people.advisorsKnown || filters.group === 'team'
    if (!row.actor || (known ? group !== filters.group : group === 'team')) return false
  }
  const day = kstDate(row.created_at) ?? ''
  if ((filters.from && day < filters.from) || (filters.to && (!day || day > filters.to))) return false
  return row.turns >= (filters.minTurns ?? 0) && row.turns <= (filters.maxTurns ?? Infinity)
}

/** 검색 칸이 권하는 사람들. 세션 많은 순, 같으면 가명순. */
export const actorOptions = (rows: Person[], people: People) =>
  [...Map.groupBy(rows.filter((row) => row.actor), (row) => row.actor!)]
    .map(([actor, list]) => ({
      actor, sessions: list.length,
      label: `${wordsOf({ actor, is_team: list.some((row) => row.is_team) }, people).filter(Boolean).join(' · ')} (${list.length})`,
    }))
    .sort((a, b) => b.sessions - a.sessions || a.actor.localeCompare(b.actor))
