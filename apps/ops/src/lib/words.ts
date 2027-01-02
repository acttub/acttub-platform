/** 화면에 적는 말: 날짜와 때, 걸린 시간, 사람이 읽는 수. 날짜는 모두 한국 날짜다. */
import { addDays, DAY, daysBetween, kstDate, kstTime } from './days'
import { num } from './format'

const HOUR = 60 * 60_000

/** 「12월 25일」. 반년 넘게 떨어진 다른 해면 연도를 붙인다. */
export function dayWord(day: string, today = kstDate(Date.now())!): string {
  const [year, month, date] = day.split('-').map(Number)
  return `${year === Number(today.slice(0, 4)) || Math.abs(daysBetween(day, today)) < 183 ? '' : `${year}년 `}${month}월 ${date}일`
}
export const weekday = (day: string): string => '일월화수목금토'[new Date(day).getUTCDay()]

const near = (day: string, today: string) => ({ 0: '오늘', 1: '어제' })[daysBetween(day, today)]
/** 「오늘」 「어제」 「12월 23일」. */
export function dateWord(value: string | null | undefined, now = Date.now()): string {
  const [day, today] = [kstDate(value), kstDate(now)!]
  return day ? near(day, today) ?? dayWord(day, today) : '—'
}
/** 「오늘 14:12」 「어제 19:10」 「12월 23일」. 이틀이 넘으면 시각은 적지 않는다. */
export function whenWord(value: string | null | undefined, now = Date.now()): string {
  const [day, today] = [kstDate(value), kstDate(now)!]
  if (!day) return '—'
  const word = near(day, today)
  return word ? `${word} ${kstTime(value)}` : dayWord(day, today)
}
/** 날짜와 시각을 늘 함께. 「12월 23일 20:41」. */
export const fullWhen = (value: string | null | undefined, now = Date.now()): string =>
  kstDate(value) ? `${dateWord(value, now)} ${kstTime(value)}` : '—'

/** 작은 수만 우리말로 센다. 「두 시간」 「5시간」, 「사흘」 「5일」. */
const DAYS = ['', '하루', '이틀', '사흘', '나흘']
const HOURS = ['', '한 ', '두 ', '세 ', '네 ']
/** 지난 만큼. 「25분」 「두 시간」 「하루」 「이틀」. */
export function spanWord(ms: number): string {
  const [days, hours, minutes] = [DAY, HOUR, 60_000].map((unit) => Math.floor(Math.max(0, ms) / unit))
  if (days) return DAYS[days] ?? `${num(days)}일`
  return hours ? `${HOURS[hours] ?? hours}시간` : `${Math.max(1, minutes)}분`
}

/** 걸린 시간. 「6분 20초」 「48초」. */
export function lengthWord(seconds: number): string {
  const [minutes, rest] = [Math.floor(seconds / 60), Math.round(seconds % 60)]
  return [minutes && `${num(minutes)}분`, (rest || !minutes) && `${rest}초`].filter(Boolean).join(' ')
}
/** 영상 길이. 「0:48」. */
export const clock = (ms: number): string => `${Math.floor(ms / 60_000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`

/** 모르는 수는 「—」다. 0 은 센 결과가 0일 때만 적는다. */
export const people = (value: number | null | undefined): string => (value == null ? '—' : `${num(value)}명`)
export const times = (value: number | null | undefined): string => (value == null ? '—' : `${num(value)}번`)
export const pieces = (value: number | null | undefined): string => (value == null ? '—' : `${num(value)}개`)

/** 받침이 있으면 앞, 없으면 뒤. josa('영상', '이', '가') */
export function josa(word: string, closed: string, open: string): string {
  const code = word.charCodeAt(word.length - 1) - 0xac00
  return word + (code >= 0 && code < 11172 && code % 28 ? closed : open)
}
export const rangeWord = (from: string, to: string, today: string): string =>
  `${dayWord(from, today)}부터 ${to === today ? '오늘' : to === addDays(today, -1) ? '어제' : dayWord(to, today)}까지`
