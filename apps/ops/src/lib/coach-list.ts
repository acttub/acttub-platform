/** 코칭 기록을 거른다. 조건은 모두 주소에 있다: end(끝난 모습, 여럿), who, days, place, turns. */
import { deviceWord, type Book } from './actors'
import { DAY } from './days'
import { coachEnd } from './records'
import { at, by, list } from './rows'
import type { SessionRow } from './snapshot'

export const ENDS = { talking: '이야기하는 중', coach: '코치가 마무리', actor: '배우가 끝냄', limit: '답 횟수를 다 씀', stopped: '중간에 멈춤', unstarted: '시작하지 않음', failed: '영상 분석 실패' }
export const WHEN = { '': '모두', d7: '지난 7일', d28: '지난 28일' }
export const PLACES = { '': '모두', iPhone: 'iPhone', 안드로이드: '안드로이드', 웹: '웹' }
export const TURNS = { '': '모두', none: '0번', few: '1–2번', many: '3번 넘게' }
export const WHO = { '': '배우만', advisor: '자문단만', team: '팀도 함께' }
type Choice<T> = Extract<keyof T, string>

export type CoachFilters = { ends: Choice<typeof ENDS>[]; days: string; place: string; turns: string; who: string }
export function coachFilters(params: URLSearchParams): CoachFilters {
  const one = (name: string, options: object) => { const value = params.get(name) ?? ''; return Object.hasOwn(options, value) ? value : '' }
  return {
    ends: [...new Set(params.getAll('end'))].filter((end): end is Choice<typeof ENDS> => Object.hasOwn(ENDS, end)),
    days: one('days', WHEN), place: one('place', PLACES), turns: one('turns', TURNS), who: one('who', WHO),
  }
}
/** 켠 조건 하나씩. 누르면 그것만 꺼지게 주소를 함께 준다. */
export function activeFilters(filters: CoachFilters): { name: string; value: string; text: string }[] {
  const { days, place, turns, who, ends } = filters
  return [
    ...(days ? [{ name: 'days', value: days, text: WHEN[days as never] as string }] : []), ...(place ? [{ name: 'place', value: place, text: place }] : []),
    ...(turns ? [{ name: 'turns', value: turns, text: `${TURNS[turns as never]} 주고받음` }] : []),
    ...ends.map((end) => ({ name: 'end', value: end, text: ENDS[end] })), ...(who ? [{ name: 'who', value: who, text: WHO[who as never] as string }] : []),
  ]
}

const turnsOf = (row: SessionRow) => row.turns_actor ?? 0
export function filterCoaching(rows: SessionRow[], { ends, days, place, turns, who }: CoachFilters, isAdvisor: (actor: string) => boolean, now = Date.now()): SessionRow[] {
  return rows.filter((row) => (who === 'team' || !row.is_team) && (who !== 'advisor' || isAdvisor(row.actor))
    && (!days || now - at(row.created_at) < Number(days.slice(1)) * DAY)
    && (!place || deviceWord(row.platform, row.device) === place)
    && (!turns || turns === (turnsOf(row) >= 3 ? 'many' : turnsOf(row) ? 'few' : 'none'))
    && (!ends.length || ends.includes(coachEnd(row, now).key as Choice<typeof ENDS>)))
}
export const coachRows = (book: Book): SessionRow[] => (list(book.core?.sessions) as SessionRow[]).toSorted(by((row) => -at(row.created_at)))

/** 기록 네 가지의 수. 모두 운영 숫자에서 세고, 못 받았으면 null 이다. */
export function recordCounts({ core, uses }: Pick<Book, 'core' | 'uses'>) {
  const count = (feature: string) => uses && uses.filter((use) => use.feature === feature).length
  return {
    sessions: count('coaching'), 'reading-sessions': count('reading'), 'challenge-videos': count('challenge'),
    uploads: Array.isArray(core?.upload_only_rows) ? list(core.upload_only_rows).filter((row) => !row.is_team).length : null,
  }
}
