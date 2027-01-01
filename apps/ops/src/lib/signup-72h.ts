/**
 * 가입한 날(KST)마다 72시간 안에 처음 시작하고 처음 끝낸 사람 수. 그로스 멘토링 Before 숫자(SOMA-678)와 같은 정의다.
 * 가입한 지 72시간이 안 된 사람이 있는 날은 숫자가 더 오를 수 있어 「관찰 중」(pending)으로 두고 합계에서 뺀다.
 * 버전을 주면 그 앱 버전으로 가입한 사람만 센다. 웹 가입과 버전 기록이 없는 가입은 빠진다.
 * 가입 시각이 시 단위로 저장돼 72시간의 끝이 최대 1시간 이르다.
 */
import { DAY } from './days'
import { by, sum, text, type Row } from './rows'
import { dateOf, noLedger, signups } from './signups'

const WINDOW = 3 * DAY

export function deriveSignup72h(core: Row | null, { version, ...range }: { from: string; to: string; asOfMs: number; version?: string | null }) {
  const missing = noLedger(core, ['signup_rows', 'activity_rows'])
  if (missing) return missing
  const people = signups(core, range, (row) => !version || text(row.signup_client) === `app/${version}`)
  const rows = [...Map.groupBy(people, (person) => person.day)].map(([day, group]) => {
    const early = group.map((person) => person.uses.filter((use) => use.at <= person.at + WINDOW))
    return {
      day: dateOf(day), signups: group.length,
      started: early.filter((uses) => uses.length).length,
      completed: early.filter((uses) => uses.some((use) => use.done)).length,
      pending: group.filter((person) => person.at + WINDOW > range.asOfMs).length,
    }
  }).sort(by((row) => row.day)).reverse()
  const done = rows.filter((row) => !row.pending)
  return {
    status: 'ready' as const, rows,
    total: {
      days: done.length, from: done.at(-1)?.day ?? null, to: done[0]?.day ?? null,
      signups: sum(done.map((row) => row.signups)), started: sum(done.map((row) => row.started)), completed: sum(done.map((row) => row.completed)),
    },
  }
}
