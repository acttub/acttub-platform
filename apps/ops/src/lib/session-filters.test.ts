import { describe, expect, it } from 'vitest'
import type { People } from './people'
import { actorOptions, hasSessionFilters, matchesSessionFilters, parseSessionFilters } from './session-filters'

const [TEAM, ADVISOR, GENERAL] = ['배우 11111111', '배우 aaaaaaaa', '배우 bbbbbbbb']
const people: People = { advisorActors: new Map([[ADVISOR, '가나']]), teamActors: new Set([TEAM]), advisorsKnown: true }
const params = (query: string) => parseSessionFilters(new URLSearchParams(query))
const row = (actor: string | null, change = {}) => ({ actor, created_at: '2026-10-10T03:00:00Z', turns: 9, ...change })
const matches = (query: string, item: ReturnType<typeof row>, known = people) => matchesSessionFilters(item, params(query), known)

describe('주소에서 읽기', () => {
  it('비어 있거나 틀린 값은 거르지 않는다', () => {
    expect(params('')).toEqual({ query: '', group: '', from: '', to: '', minTurns: null, maxTurns: null })
    for (const query of ['', 'q=%20%20&group=vip&from=2026-1-1&to=어제&min_turns=-3&max_turns=abc', 'min_turns=']) expect(hasSessionFilters(params(query))).toBe(false)
    expect(hasSessionFilters(params('max_turns=0'))).toBe(true)
  })

  it('예전 actor 주소와 「배우」 머리말도 검색어로 받는다', () => {
    for (const query of ['actor=aaaaaaaa', 'q=배우 AAAAAAAA', 'q=배우aaaaaaaa']) expect(params(query).query).toBe('aaaaaaaa')
  })
})

describe('거르기', () => {
  it.each([
    ['q=aaaa', ADVISOR, GENERAL], ['q=가나', ADVISOR, GENERAL], ['q=자문', ADVISOR, GENERAL], ['q=팀', TEAM, GENERAL], ['q=aaaa', ADVISOR, null],
    ['group=advisor', ADVISOR, GENERAL], ['group=general', GENERAL, ADVISOR], ['group=general', GENERAL, TEAM], ['group=team', TEAM, ADVISOR],
    ['group=general', GENERAL, null],
  ])('%s: %s 는 남기고 %s 는 뺀다', (query, kept, dropped) => {
    expect([matches(query, row(kept)), matches(query, row(dropped))]).toEqual([true, false])
  })

  it('가명 목록에 없어도 서버가 팀이라고 한 세션은 팀이다', () => {
    const item = row(GENERAL, { is_team: true })
    expect([matches('q=팀', item), matches('group=team', item), matches('group=general', item)]).toEqual([true, true, false])
  })

  it('자문단 목록을 모르면 자문단과 일반은 가르지 않고 팀만 가른다', () => {
    const unknown = { ...people, advisorActors: new Map(), advisorsKnown: false }
    expect(['general', 'advisor', 'team'].map((group) => [matches(`group=${group}`, row(ADVISOR), unknown), matches(`group=${group}`, row(TEAM), unknown)]))
      .toEqual([[true, false], [true, false], [false, true]])
  })

  it('날짜 범위는 한국 날짜로 양 끝을 포함한다', () => {
    const inside = (created_at: string) => matches('from=2026-10-10&to=2026-10-12', row(GENERAL, { created_at }))
    expect(['2026-10-09T15:00:00Z', '2026-10-12T14:59:00Z'].map(inside)).toEqual([true, true])
    expect(['2026-10-09T14:59:00Z', '2026-10-12T15:00:00Z', 'not a date'].map(inside)).toEqual([false, false, false])
  })

  it('턴 수 범위는 양 끝을 포함한다', () => {
    expect([4, 5, 13, 14].map((turns) => matches('min_turns=5&max_turns=13', row(GENERAL, { turns })))).toEqual([false, true, true, false])
  })
})

describe('이름', () => {
  const named = { ...people, actorNames: new Map([[GENERAL, '명 은혜']]) }
  it('프로필 이름 일부로, 공백 없이도 찾는다. 이름 표가 없으면 가명으로만 찾는다', () => {
    for (const query of ['q=명은혜', 'q=은혜']) expect([matches(query, row(GENERAL), named), matches(query, row(ADVISOR), named)]).toEqual([true, false])
    expect([matches('q=은혜', row(GENERAL)), matches('q=bbbb', row(GENERAL))]).toEqual([false, true])
  })

  it('고르는 칸은 세션 많은 순으로 이름, 자문위원, 팀을 붙인다', () => {
    const rows = [GENERAL, GENERAL, ADVISOR, TEAM, null].map((actor) => ({ actor }))
    expect(actorOptions(rows, named).map((item) => item.label)).toEqual(['배우 bbbbbbbb · 명 은혜 (2)', '배우 11111111 · 팀 (1)', '배우 aaaaaaaa · 자문 가나 (1)'])
  })
})
