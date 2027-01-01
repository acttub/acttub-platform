/** 누가 Pro 구독 중인가(SOMA-963). 볼 때만 부르고 이름은 저장본에 남기지 않는다. 숫자와 목록에서 팀 계정은 뺀다. */
import { z } from 'astro/zod'
import { addMonths, kstDate } from './days'
import { num } from './format'
import { teamActorsJson } from './private-data'
import { at, by, sum } from './rows'
import { adminRead } from './schema'
import { dayWord } from './words'

const text = z.string()
const person = z.object({ actor: text, name: text.nullable(), nickname: text.nullable(), is_team: z.boolean() })
const subscriber = person.extend({
  signed_up_at: text.nullable(), provider: text, plan: text, amount: z.number(), status: text, pro_now: z.boolean(), period_start: text.nullable(),
  period_end: text.nullable(), canceled_at: text.nullable(), subscribed_at: text, paid_amount: z.number(), paid_count: z.number(),
})
const grant = person.extend({ reason: text, starts_at: text, ends_at: text, state: text })
const payload = z.object({ generated_at: text, subscriptions: z.array(subscriber), grants: z.array(grant) })
export type Person = z.infer<typeof person>
export type Subscriber = z.infer<typeof subscriber>
export type Grant = z.infer<typeof grant>

export const teamNames = () => new Map(teamActorsJson().actors.map((item) => [item.actor, item.who]))
export const readSubscribers = (timeoutMs?: number) => adminRead('/subscribers', payload, {
  timeoutMs,
  subject: '구독', query: { team_actors: [...teamNames().keys()] }, invalid: '운영 API subscribers 응답 형식이 예상과 다르다',
})

/** 프로필 이름 → 닉네임 → 팀 목록 이름 → 가명 순으로 있는 것을 쓴다. */
export const personLabel = (row: Omit<Person, 'is_team'>, names: Map<string, string>): string =>
  row.name || row.nickname || names.get(row.actor) || `배우 ${row.actor}`

/** 탭의 순서이기도 하다. */
export const STATES = { subscribed: '구독 중', ending: '곧 끝남', past_due: '결제 안 됨', ended: '끝남' }
export type State = keyof typeof STATES
/** Pro 여부는 서버 판정(pro_now)을 그대로 쓴다. 해지했어도 이번 기간이 남았으면 Pro 다. 결제가 안 된 것은 다시 시도하는 동안 Pro 여도 따로 본다. */
export function subscriptionState(row: Pick<Subscriber, 'status' | 'pro_now'>): State {
  if (row.status === 'past_due') return 'past_due'
  return !row.pro_now ? 'ended' : row.status === 'canceled' ? 'ending' : 'subscribed'
}
export const isPro = (row: Pick<Subscriber, 'status' | 'pro_now'>): boolean => ['subscribed', 'ending'].includes(subscriptionState(row))

/** 먼저 챙길 것부터: 끝나는 날과 결제할 날이 가까운 순, 끝난 것은 최근 순이다. */
export const inState = (rows: Subscriber[], state: State): Subscriber[] => rows.filter((row) => !row.is_team && subscriptionState(row) === state)
  .sort(by((row) => (state === 'ended' ? -at(row.period_end) : at(row.period_end)) || 0, (row) => -at(row.subscribed_at)))

const STORES: Record<string, string> = { apple: 'App Store', google: 'Play 스토어', toss: '웹에서 카드로' }
export const storeWord = (row: Subscriber): string => STORES[row.provider] ?? row.provider
export const priceWord = (row: Subscriber): string => `${row.plan === 'yearly' ? '1년' : '1개월'} ${num(row.amount)}원`
/** 「1월 9일」. 올해가 아니어도 석 달 안이면 연도를 적지 않고, 더 먼 내년이면 「(내년)」을 붙인다. */
export function dueWord(value: string | null, now = Date.now()): string {
  const [day, today] = [kstDate(value), kstDate(now)!]
  if (!day) return '—'
  const years = Number(day.slice(0, 4)) - Number(today.slice(0, 4))
  const short = dayWord(day, day)
  return years === 0 || (years === 1 && day < addMonths(today, 3)) ? short : years === 1 ? `${short}(내년)` : dayWord(day, today)
}

/** 구독 장부(끝난 것 포함)로 그때의 수를 센다. 끝난 구독은 마지막 기간이 끝난 날까지 Pro 였다. */
const wasPro = (row: Subscriber, when: number) => at(row.subscribed_at) <= when && (isPro(row) || at(row.period_end) > when)
const DAY_MS = 86_400_000
export function countSubscribers(all: Subscriber[], signups: string[] | null, now = Date.now()) {
  const rows = all.filter((row) => !row.is_team), before = now - 30 * DAY_MS
  const month = addMonths(kstDate(now)!, 0), last = addMonths(month, -1)
  const within = (pick: (row: Subscriber) => string | null, from: string, to?: string) => rows.filter((row) => { const day = kstDate(pick(row)) ?? ''; return day >= from && (!to || day < to) }).length
  const pro = { now: rows.filter(isPro).length, before: rows.filter((row) => wasPro(row, before)).length }
  const people = signups && { now: signups.length, before: signups.filter((value) => at(value) <= before).length }
  return {
    pro, people,
    started: { now: within((row) => row.subscribed_at, month), before: within((row) => row.subscribed_at, last, month) },
    canceled: { now: within((row) => row.canceled_at, month), before: within((row) => row.canceled_at, last, month) },
  }
}
/** 「100명에 2명」. 한 명이 안 되면 「1,000명에 3명」으로 센다. */
export function perPeople(part: number, whole: number): string {
  if (!whole) return '—'
  const unit = part && part / whole < 0.01 ? 1000 : 100
  return `${num(unit)}명에 ${num(Math.round((part / whole) * unit))}명`
}

/** 카드로 결제한 횟수. 스토어 결제는 스토어 장부에만 있어 모른다. */
export const paidTimes = (rows: Subscriber[]): number | null => (rows.some((row) => row.provider !== 'toss') ? null : sum(rows.map((row) => row.paid_count)))
