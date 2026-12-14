import { describe, expect, it } from 'vitest'
import { advisorActorNames } from './advisor-sessions'
import {
  actorOptions,
  hasSessionFilters,
  kstDate,
  matchesSessionFilters,
  normalizeActor,
  parseSessionFilters,
  sessionFilterQuery,
  type GroupContext,
} from './session-filters'

const ctx: GroupContext = {
  advisorActors: new Map([['배우 aaaaaaaa', '가나']]),
  teamActors: new Set(['배우 11111111']),
  advisorsKnown: true,
}
const TEAM = '배우 11111111'
const ADV = '배우 aaaaaaaa'
const GEN = '배우 bbbbbbbb'

function params(query: string) {
  return parseSessionFilters(new URLSearchParams(query))
}

describe('parseSessionFilters', () => {
  it('비어 있으면 필터 없음', () => {
    const filters = params('')
    expect(hasSessionFilters(filters)).toBe(false)
    expect(filters).toEqual({ query: '', group: '', from: '', to: '', minTurns: null, maxTurns: null })
  })

  it('잘못된 값은 버린다', () => {
    const filters = params('q=%20%20&group=vip&from=2026-1-1&to=어제&min_turns=-3&max_turns=abc')
    expect(hasSessionFilters(filters)).toBe(false)
  })

  it('가명은 8자리·배우 접두어 둘 다 받는다', () => {
    expect(normalizeActor('AAAAAAAA')).toBe(ADV)
    expect(normalizeActor('배우 aaaaaaaa')).toBe(ADV)
    expect(normalizeActor('배우aaaaaaaa')).toBe(ADV)
    expect(normalizeActor('aaaa')).toBe('')
  })

  it('쿼리로 되돌리면 같은 필터가 된다', () => {
    const filters = params('q=aaaa&group=advisor&from=2026-10-01&to=2026-10-18&min_turns=5&max_turns=20')
    expect(parseSessionFilters(sessionFilterQuery(filters))).toEqual(filters)
  })
})

describe('kstDate', () => {
  it('한국 날짜로 자른다 — UTC 15시는 다음 날', () => {
    expect(kstDate('2026-10-17T15:30:00+00:00')).toBe('2026-10-18')
    expect(kstDate('2026-10-17T14:59:00Z')).toBe('2026-10-17')
    expect(kstDate('not a date')).toBe('')
  })
})

describe('matchesSessionFilters', () => {
  const row = (actor: string | null, at = '2026-10-10T03:00:00Z', turns = 9, is_team = false) =>
    ({ actor, created_at: at, turns, is_team })

  it('사용자 검색: 가명 일부·배우 접두어·대소문자', () => {
    for (const q of ['aaaa', '배우 AAAA', '배우aaaaaaaa']) {
      expect(matchesSessionFilters(row(ADV), params(`q=${encodeURIComponent(q)}`), ctx)).toBe(true)
      expect(matchesSessionFilters(row(GEN), params(`q=${encodeURIComponent(q)}`), ctx)).toBe(false)
    }
  })

  it('사용자 검색: 자문위원 이름·자문·팀', () => {
    expect(matchesSessionFilters(row(ADV), params('q=가나'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN), params('q=가나'), ctx)).toBe(false)
    expect(matchesSessionFilters(row(ADV), params('q=자문'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(TEAM), params('q=팀'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN, undefined, 9, true), params('q=팀'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(null), params('q=aaaa'), ctx)).toBe(false)
  })

  it('예전 actor 주소도 검색어로 받는다', () => {
    expect(params('actor=aaaaaaaa').query).toBe('aaaaaaaa')
  })

  it('구분: 자문단 / 일반 / 팀(is_team 또는 팀 가명)', () => {
    expect(matchesSessionFilters(row(ADV), params('group=advisor'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN), params('group=advisor'), ctx)).toBe(false)
    expect(matchesSessionFilters(row(GEN), params('group=general'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(ADV), params('group=general'), ctx)).toBe(false)
    expect(matchesSessionFilters(row(TEAM), params('group=general'), ctx)).toBe(false)
    expect(matchesSessionFilters(row(TEAM), params('group=team'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN, undefined, 9, true), params('group=team'), ctx)).toBe(true)
    expect(matchesSessionFilters(row(null), params('group=general'), ctx)).toBe(false)
  })

  it('자문단 목록을 모르면 자문단/일반은 거르지 않고 팀만 뺀다', () => {
    const unknown = { ...ctx, advisorActors: new Map(), advisorsKnown: false }
    expect(matchesSessionFilters(row(ADV), params('group=general'), unknown)).toBe(true)
    expect(matchesSessionFilters(row(GEN), params('group=advisor'), unknown)).toBe(true)
    expect(matchesSessionFilters(row(TEAM), params('group=advisor'), unknown)).toBe(false)
    expect(matchesSessionFilters(row(TEAM), params('group=team'), unknown)).toBe(true)
  })

  it('날짜 범위는 양 끝 포함, 한국 날짜 기준', () => {
    const filters = params('from=2026-10-10&to=2026-10-12')
    expect(matchesSessionFilters(row(GEN, '2026-10-09T15:00:00Z'), filters, ctx)).toBe(true) // KST 10/10 00:00
    expect(matchesSessionFilters(row(GEN, '2026-10-09T14:59:00Z'), filters, ctx)).toBe(false)
    expect(matchesSessionFilters(row(GEN, '2026-10-12T14:59:00Z'), filters, ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN, '2026-10-12T15:00:00Z'), filters, ctx)).toBe(false)
  })

  it('턴 수 범위는 양 끝 포함', () => {
    const filters = params('min_turns=5&max_turns=13')
    expect(matchesSessionFilters(row(GEN, undefined, 5), filters, ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN, undefined, 13), filters, ctx)).toBe(true)
    expect(matchesSessionFilters(row(GEN, undefined, 4), filters, ctx)).toBe(false)
    expect(matchesSessionFilters(row(GEN, undefined, 14), filters, ctx)).toBe(false)
  })
})

describe('이름 검색', () => {
  const named: GroupContext = { ...ctx, actorNames: new Map([[GEN, '명 은혜']]) }
  const row = (actor: string) => ({ actor, created_at: '2026-10-10T03:00:00Z', turns: 9 })
  it('프로필 이름 일부·공백 무시로 찾는다', () => {
    expect(matchesSessionFilters(row(GEN), parseSessionFilters(new URLSearchParams('q=명은혜')), named)).toBe(true)
    expect(matchesSessionFilters(row(GEN), parseSessionFilters(new URLSearchParams('q=은혜')), named)).toBe(true)
    expect(matchesSessionFilters(row(ADV), parseSessionFilters(new URLSearchParams('q=은혜')), named)).toBe(false)
  })
  it('이름 표가 없으면 가명 검색만 된다', () => {
    expect(matchesSessionFilters(row(GEN), parseSessionFilters(new URLSearchParams('q=은혜')), ctx)).toBe(false)
    expect(matchesSessionFilters(row(GEN), parseSessionFilters(new URLSearchParams('q=bbbb')), ctx)).toBe(true)
  })
  it('선택 목록에 이름을 붙인다', () => {
    expect(actorOptions([{ actor: GEN }], named)[0].label).toBe('배우 bbbbbbbb · 명 은혜 (1)')
  })
})

describe('actorOptions', () => {
  it('세션 많은 순, 자문위원 이름·팀 표시', () => {
    const options = actorOptions([
      { actor: GEN }, { actor: GEN }, { actor: ADV }, { actor: TEAM }, { actor: null },
    ], ctx)
    expect(options.map((item) => item.label)).toEqual([
      '배우 bbbbbbbb (2)',
      '배우 11111111 · 팀 (1)',
      '배우 aaaaaaaa · 자문 가나 (1)',
    ])
  })
})

describe('advisorActorNames', () => {
  it('8자리 가명을 화면 가명으로 맞추고 이름을 붙인다', () => {
    const names = new Map([['a'.repeat(64), '가나']])
    const base = { created_at: '2026-10-10T00:00:00Z', persona: null, status: null, close_reason: null,
      situation: null, character_context: null, goal: null, turns: [], video_url: null }
    const actors = advisorActorNames([
      { ...base, coach_session_id: '1', actor: 'AAAAAAAA', advisor_hash: 'a'.repeat(64) },
      { ...base, coach_session_id: '2', actor: 'cccccccc', advisor_hash: 'f'.repeat(64) },
    ], names)
    expect(actors.get(ADV)).toBe('가나')
    expect(actors.get('배우 cccccccc')).toBe('미등록 자문위원')
  })
})
