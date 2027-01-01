/** 이용 화면의 숫자: 가입하고 다시 오기까지, 처음 사흘, 가입한 주마다 다시 온 사람, 기기, 코칭이 끝난 모습. */
import { deviceWord } from './actors'
import { ENDS } from './coach-list'
import { addDays, DAY } from './days'
import { coachEnd } from './records'
import { at, by, countEach, list, median, sum, type Row } from './rows'
import { dateOf, signups, type Person } from './signups'
import { dataOf, realSessions, type SnapshotLike } from './snapshot'
import { within, type Use } from './uses'

type Span = { from: string; to: string }
/**
 * 들어온 날(signup_rows 의 active_days, V41 user_active_days)이 빠짐없이 남은 첫날. 운영 배포(2026-10-12) 때 남아 있던 토큰으로
 * 거슬러 채웠는데, 갱신한 토큰은 폐기 30일 뒤 지워져 그 전 날은 일부만 있다.
 */
const ACTIVE_DAYS_COMPLETE_SINCE = '2026-09-13'
/** 가입한 날 말고 들어온 날들. 들어온 날은 앱이나 웹에서 로그인을 이어 간 날이다. */
const laterDays = ({ row, day }: Person): string[] => (Array.isArray(row.active_days) ? row.active_days : []).filter((each: string) => each > dateOf(day))
/** 그 기간에 가입한 사람들. 탈퇴한 사람은 들어온 날이 지워져 다시 오지 않은 것으로 센다. */
export const joined = (core: Row | null, span: Span, asOfMs: number): Person[] | null =>
  Array.isArray(core?.signup_rows) && Array.isArray(core.activity_rows) ? signups(core, { ...span, asOfMs }) : null

/** 이 사람들이 어디까지 갔나. 들어온 날을 다 적기 전에 가입한 사람이 끼거나, 가입하고 7일이 지난 사람이 없으면 모르는 것(null)이다. */
export function comeBack(people: Person[], today: string) {
  const known = people.every((person) => dateOf(person.day) >= ACTIVE_DAYS_COMPLETE_SINCE)
  const second = people.filter((person) => dateOf(person.day + 7) <= today)
  return {
    signup: people.length,
    started: people.filter(({ uses }) => uses.length > 0).length,
    completed: people.filter(({ uses }) => uses.some((use) => use.done)).length,
    again: known ? people.filter((person) => laterDays(person).length > 0).length : null,
    second: known && second.length ? second.filter((person) => laterDays(person).some((day) => day >= dateOf(person.day + 7) && day < dateOf(person.day + 14))).length : null,
  }
}

const EARLY = 3 * DAY
/** 가입하고 사흘 동안 한 것. 아직 사흘이 안 된 사람은 더 할 수 있으므로 따로 센다. */
export function firstDays(people: Person[], asOfMs: number) {
  const [done, waiting] = [people.filter((person) => person.at + EARLY <= asOfMs), people.filter((person) => person.at + EARLY > asOfMs)]
  const own = done.map((person) => ({ person, uses: person.uses.filter((use) => use.at <= person.at + EARLY) }))
  return {
    people: done.length,
    started: own.filter(({ uses }) => uses.length).length,
    completed: own.filter(({ uses }) => uses.some((use) => use.done)).length,
    wait: median(own.flatMap(({ person, uses }) => (uses.length ? [uses[0].at - person.at] : []))),
    waiting: waiting.length,
    waitingSince: waiting.length ? dateOf(Math.min(...waiting.map((person) => person.day))) : null,
  }
}

/** 마지막 날에서 거슬러 7일씩 네 주. 칸은 가입한 사람 100명에 몇 명이 그 주에 (가입한 날 말고) 들어왔는지다. 덜 지난 주는 null 이다. */
export function weeksAfter(core: Row | null, { to }: Pick<Span, 'to'>, today: string, asOfMs: number) {
  const start = addDays(to, -27)
  const people = start >= ACTIVE_DAYS_COMPLETE_SINCE ? joined(core, { from: start, to }, asOfMs) : null
  return people && [0, 7, 14, 21].map((after) => {
    const from = addDays(start, after)
    const own = people.filter((person) => dateOf(person.day) >= from && dateOf(person.day) <= addDays(from, 6))
    return {
      from, people: own.length,
      cells: [0, 7, 14, 21].map((later) => {
        const [first, last] = [addDays(from, later), addDays(from, later + 6)]
        if (last > today || !own.length) return null
        return Math.round((own.filter((person) => laterDays(person).some((day) => day >= first && day <= last)).length / own.length) * 100)
      }),
    }
  })
}

/** 연습한 배우를 가입한 기기로 나눈다. 연습할 때 쓴 기기는 서버가 주지 않는다. */
export const byDevice = (uses: Use[]): [string, number][] =>
  countEach([...new Map(uses.map((use) => [use.actor, deviceWord(use.platform, use.device) || '모름'])).values()])

const TURNS: [string, number, number][] = [['1–2번', 1, 2], ['3–4번', 3, 4], ['5–6번', 5, 6], ['7번 넘게', 7, Infinity]]
const MOST = 1_000
/** 그 기간의 코칭. 서버는 코칭 기록을 최근 1,000개만 주므로, 그보다 오래된 날이 끼면 모르는 것(null)이다. */
export function coachingIn(snapshot: SnapshotLike, span: Span, now = Date.now()) {
  const sent = dataOf(snapshot, 'core')?.sessions
  if (!Array.isArray(sent)) return null
  if (sent.length >= MOST && Math.min(...sent.map((row) => at(row?.created_at)).filter(Boolean)) > at(`${span.from}T00:00:00+09:00`)) return null
  const rows = within(realSessions(snapshot), span).map((row) => ({ end: coachEnd(row, now), answers: row.turns_actor ?? 0 }))
  const answers = rows.map((row) => row.answers).filter((count) => count > 0)
  return {
    all: rows.length,
    finished: rows.filter(({ end }) => ['coach', 'actor', 'limit'].includes(end.key)).length,
    ends: [...Map.groupBy(rows, ({ end }) => end.key)].map(([key, own]) => ({ key, text: ENDS[key as keyof typeof ENDS] ?? own[0].end.text, count: own.length })).sort(by((end) => -end.count)),
    answered: answers.length, answers: median(answers),
    turns: TURNS.map(([text, from, to]) => ({ text, count: answers.filter((count) => count >= from && count <= to).length })),
  }
}

/** 서버가 날마다 세어 준 수(최근 42일)를 기간만큼 더한다. 그보다 오래된 날이 끼면 null 이다. */
export function daysSum(days: unknown, span: Span, ...keys: string[]): number | null {
  const rows = list(days)
  if (!rows.some((row) => row.date <= span.from)) return null
  return sum(rows.filter((row) => row.date >= span.from && row.date <= span.to).flatMap((row) => keys.map((key) => Number(row[key]) || 0)))
}
