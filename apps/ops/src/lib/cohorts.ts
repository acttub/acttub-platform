/** 리텐션: 같은 주(날)에 시작한 사람들이 몇 주(며칠) 뒤에도 다시 왔나 (SOMA-667). */
import { addDays, daysBetween, kstDate, md, mdWeekday } from './days'
import { pick } from './format'
import { list, sum, type Row } from './rows'
import { coreClock, dataOf, pct, type SnapshotLike } from './snapshot'

export type PromptChange = { date: string; sha: string; title: string; pr: number | null }

/** KST 날짜가 속한 주의 월요일. */
export const mondayOf = (day: string): string => addDays(day, -((new Date(day).getUTCDay() + 6) % 7))

/**
 * 원장: 운영 API ops-core 의 signup_rows[].active_days — 그 사람이 서비스에 들어온 한국 날짜 목록(V41
 * user_active_days, 토큰을 받거나 갱신한 날). 가입하는 순간 토큰을 받으므로 "첫 접속일 = 가입일"이다. 그래서
 * 코호트는 가입한 날·주 하나로 묶는다. 팀은 서버가 이미 뺐다(signup_rows).
 *
 * 기록은 V41 운영 배포(2026-10-12) 때 남아 있던 토큰으로 거슬러 채워졌다. 갱신으로 소진된 토큰은 폐기 30일 뒤
 * 지워지므로 빠짐없는 날은 9/13부터다(그 전 날은 갱신 없이 만료된 토큰만 남아 일부만 있다). 그래서 기록 시작(since)을
 * 그날로 못박고, 시작이 그 앞인 코호트는 보이지 않는다. dev 처럼 기록이 더 늦게 시작하면 가장 이른 날 다음 날을 쓴다.
 *
 * 접속일이 하나도 없는 가입은 뺀다 — 탈퇴(게스트 파기 포함)하면 접속일을 지우므로, 남기면 분모에만 들어간다.
 */
export const ACTIVE_DAYS_COMPLETE_SINCE = '2026-09-13'

export const RETENTION_UNIT = { week: '주', day: '일' }
export type RetentionUnit = keyof typeof RETENTION_UNIT
/**
 * 무엇을 했으면 "다시 왔다"로 보나(c_by).
 * - visit: 앱·웹에 들어옴(접속일). 코호트 = 가입한 날·주. 기록은 9/13부터.
 * - coaching·reading: 그 기능을 씀(activity_rows — 코칭은 연습 세션을 만든 날, 리딩은 회차를 시작한 날).
 * - total(종합 사용): 코칭·리딩·챌린지 업로드(challenge_entries를 만든 날, 지운 참여작 제외) 중 하나라도 함.
 *   코호트 = 그 기능(종합은 셋 중 아무거나)을 처음 쓴 날·주. 원장이 처음부터 있어 기록 시작 제한이 없다. 팀은 서버가 이미 뺐다.
 */
export const RETENTION_BY = { visit: '방문', coaching: '코칭 사용', reading: '리딩 사용', total: '종합 사용' }
export type RetentionBy = keyof typeof RETENTION_BY
export const parseRetentionBy = (params: URLSearchParams): RetentionBy => pick(params, 'c_by', RETENTION_BY, 'visit')

const LEDGER = { visit: '접속', coaching: '코칭', reading: '리딩', total: '코칭·리딩·챌린지 업로드' }
const FEATURES = { coaching: ['coaching'], reading: ['reading'], total: ['coaching', 'reading', 'challenge'] }
const later = (a: string, b: string) => (a > b ? a : b)

/** 사람마다 묶는 날(가입한 날, 또는 그 기능을 처음 쓴 날)과 온 날들(이른 순). */
function members(rows: Row[], by: RetentionBy, today: string) {
  const come = (days: (string | null)[]) => days.filter((day) => day !== null && day <= today).sort() as string[]
  const people = by === 'visit'
    ? rows.map((row) => ({ anchor: kstDate(row.signup_at), days: come(row.active_days ?? []) }))
    : Map.groupBy(rows.filter((row) => !row.is_team && FEATURES[by].includes(row.feature)), (row) => row.actor).values()
      .map((own) => come(own.map((row) => kstDate(row.created_at)))).map((days) => ({ anchor: days[0], days }))
  return [...people].filter((person): person is { anchor: string; days: string[] } => !!person.anchor && person.days.length > 0)
}

export function deriveRetention(
  snapshot: SnapshotLike, unit: RetentionUnit = 'week', dayCount = 28, promptChanges: PromptChange[] = [], by: RetentionBy = 'visit',
) {
  const unavailable = (reason: string) => ({ status: 'unavailable' as const, reason })
  const source = by === 'visit' ? 'signup_rows' : 'activity_rows'
  const ledger = dataOf(snapshot, 'core')?.[source]
  if (!Array.isArray(ledger)) return unavailable(`운영 API가 ${source}를 주지 않았다(운영 DB 바로 읽기가 실패했을 수 있다)`)
  const rows = list(ledger)
  if (by === 'visit' && !rows.some((row) => Array.isArray(row.active_days))) {
    return unavailable('운영 API가 아직 접속일(active_days)을 주지 않는다 — 서버 배포(SOMA-667) 전이다')
  }
  const today = coreClock(snapshot).asOfDay
  const people = members(rows, by, today)
  if (!people.length) return unavailable(`${LEDGER[by]} 기록이 아직 한 줄도 없다`)

  const step = unit === 'week' ? 7 : 1
  const cellOf = unit === 'week' ? mondayOf : (day: string) => day
  const earliest = people.map((person) => person.days[0]).sort()[0]
  const since = by === 'visit' ? later(addDays(earliest, 1), ACTIVE_DAYS_COMPLETE_SINCE) : earliest
  let first = cellOf(since)
  // 접속일은 9/13 전 날이 일부만 있어 그 날이 섞인 주를 뺀다. 코칭·리딩·챌린지 원장은 처음부터 있어 그대로 둔다.
  if (by === 'visit' && first < since) first = addDays(first, step)
  if (unit === 'day') first = later(first, addDays(today, 1 - dayCount))

  const byCell = Map.groupBy(people.map(({ anchor, days }) => ({ anchor, last: days.at(-1)!, cells: new Set(days.map(cellOf)) })), ({ anchor }) => cellOf(anchor))
  const length = Math.max(0, daysBetween(first, cellOf(today)) / step + 1)
  const weekAgo = addDays(today, -6)
  const cohorts = Array.from({ length }, (_, index) => {
    const start = addDays(first, step * index)
    const own = byCell.get(start) ?? []
    return {
      start,
      label: unit === 'week' ? `${md(start)}~${md(addDays(start, 6))}` : mdWeekday(start),
      size: own.length,
      // 마지막 칸은 아직 안 끝난 이번 주(오늘)다.
      cells: Array.from({ length: length - index }, (_, ahead) => {
        const cell = addDays(start, step * ahead)
        const count = own.filter((person) => person.cells.has(cell)).length
        return { count, pct: pct(count, own.length), partial: ahead === length - index - 1 }
      }),
      now: own.filter((person) => person.last >= weekAgo).length,
      returned: own.filter((person) => person.last > person.anchor).length,
      prompts: promptChanges.filter((change) => change.date >= start && change.date < addDays(start, step)),
    }
  })
  // 다음 칸(+1)이 끝난 코호트만, 인원 가중.
  const settled = cohorts.filter((cohort) => cohort.cells.length > 2)
  const [base, count] = [sum(settled.map((cohort) => cohort.size)), sum(settled.map((cohort) => cohort.cells[1].count))]
  return {
    status: 'ready' as const,
    by,
    since,
    maxSpan: Math.max(0, length - 1),
    cohorts,
    next: { count, base, pct: pct(count, base) },
    totals: {
      size: sum(cohorts.map((cohort) => cohort.size)),
      now: sum(cohorts.map((cohort) => cohort.now)),
      returned: sum(cohorts.map((cohort) => cohort.returned)),
    },
  }
}
