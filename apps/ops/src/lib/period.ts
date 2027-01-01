/** 화면 오른쪽 위에서 고르는 기간. 주소의 ?p= 하나로 정하고, 견주는 것은 늘 바로 앞의 같은 길이다. */
import { addDays, addMonths, daysBetween, kstDate, md } from './days'
import { coreClock, dataOf, type SnapshotLike } from './snapshot'
import { dayWord, weekday } from './words'

export type Period = {
  /** 주소에 적는 값. 기본(지난 7일)은 빈 글이다. */
  key: string
  label: string
  from: string
  to: string
  days: number
  before: { from: string; to: string }
  /** 숫자 아래에 적는 앞 기간의 이름. 「앞 주」 「앞 28일」. */
  beforeWord: string
  nowWord: string
}

/** 숫자가 담긴 마지막 날. 하루 한 번 뜨는 백업이면 그날은 몇 시간뿐이라 전날까지로 본다. 숫자가 없으면 오늘이다. */
export function lastDay(snapshot: SnapshotLike): string {
  const core = dataOf(snapshot, 'core')
  const { asOfDay, basisDay } = coreClock(snapshot)
  return !core ? kstDate(Date.now())! : core.source === 'backup' ? basisDay : asOfDay
}

const isDay = (value: string) => /^\d{4}-\d\d-\d\d$/.test(value) && kstDate(`${value}T00:00:00+09:00`) === value
function span(key: string, end: string): [label: string, from: string, to: string] | null {
  if (key === '28') return ['지난 28일', addDays(end, -27), end]
  if (key === 'month') return ['이번 달', addMonths(end, 0), end]
  if (key === 'last') return ['지난달', addMonths(end, -1), addDays(addMonths(end, 0), -1)]
  const [from, to, more] = key.split('~')
  if (more !== undefined || !to || !isDay(from) || !isDay(to) || from > to || from > end) return null
  const last = to > end ? end : to
  return [from === last ? dayWord(from, end) : `${dayWord(from, end)}–${dayWord(last, end)}`, from, last]
}

export function readPeriod(params: URLSearchParams, end: string): Period {
  // 날짜를 직접 고르면 두 칸이 from 과 to 로 온다.
  const wanted = params.get('from') && params.get('to') ? `${params.get('from')}~${params.get('to')}` : params.get('p') ?? ''
  const found = span(wanted, end)
  const [label, from, to] = found ?? ['지난 7일', addDays(end, -6), end]
  const days = daysBetween(from, to) + 1
  return {
    key: found ? wanted : '', label, from, to, days,
    before: { from: addDays(from, -days), to: addDays(from, -1) },
    beforeWord: days === 7 ? '앞 주' : `앞 ${days}일`,
    nowWord: days === 7 && to === end ? '이번 주' : '이 기간',
  }
}

/** 그래프 아래에 적는 날들. 한 주면 「19 토」, 더 길면 「12/19」. */
export const dayTicks = ({ from, days }: Pick<Period, 'from' | 'days'>, today: string): string[] =>
  Array.from({ length: days }, (_, index) => addDays(from, index)).map((day) => (day === today ? '오늘' : days > 7 ? md(day) : `${Number(day.slice(8))} ${weekday(day)}`))

/** 고르는 칸에 늘어놓는 것. */
export const periodChoices = (end: string): Period[] => ['', '28', 'month', 'last'].map((key) => readPeriod(new URLSearchParams({ p: key }), end))
