/** 누가 Pro 구독 중인가(SOMA-963). 볼 때만 부르고 이름은 저장본에 남기지 않는다. 팀 계정은 빼지 않고 표시만 한다. */
import { z } from 'astro/zod'
import { teamActorsJson } from './private-data'
import { adminRead } from './schema'

const text = z.string()
const person = z.object({ actor: text, name: text.nullable(), nickname: text.nullable(), is_team: z.boolean() })
const subscriber = person.extend({
  signed_up_at: text.nullable(), provider: text, plan: text, amount: z.number(), status: text, pro_now: z.boolean(), period_start: text.nullable(),
  period_end: text.nullable(), canceled_at: text.nullable(), subscribed_at: text, paid_amount: z.number(), paid_count: z.number(),
})
const payload = z.object({
  generated_at: text, subscriptions: z.array(subscriber),
  grants: z.array(person.extend({ reason: text, starts_at: text, ends_at: text, state: text })),
})
export type Person = z.infer<typeof person>
export type Subscriber = z.infer<typeof subscriber>
type Payload = z.infer<typeof payload>

export const teamNames = () => new Map(teamActorsJson().actors.map((item) => [item.actor, item.who]))
export const readSubscribers = (timeoutMs?: number) => adminRead('/subscribers', payload, {
  timeoutMs,
  subject: '구독', query: { team_actors: [...teamNames().keys()] }, invalid: '운영 API subscribers 응답 형식이 예상과 다르다',
})

/** 프로필 이름 → 닉네임 → 팀 목록 이름 → 가명 순으로 있는 것을 쓴다. */
export const personLabel = (row: Omit<Person, 'is_team'>, names: Map<string, string>): string =>
  row.name || row.nickname || names.get(row.actor) || `배우 ${row.actor}`

export const PROVIDER_LABEL: Record<string, string> = { apple: '앱스토어', google: 'Play', toss: '웹(토스)' }
export const STATE_LABEL = { subscribed: '구독 중', canceled_pro: '해지함 · 기간 끝까지 Pro', past_due: '결제 실패 · 재시도 중', ended: '끝남' }
/** 목록에 보이는 순서이기도 하다. */
const STATES = Object.keys(STATE_LABEL) as (keyof typeof STATE_LABEL)[]

/** Pro 여부는 서버 판정(pro_now)을 그대로 쓴다. 해지했어도 이번 기간이 남았으면 Pro 다. 결제 실패는 재시도 동안 Pro 여도 따로 보인다. */
export function subscriptionState(row: Pick<Subscriber, 'status' | 'pro_now'>): keyof typeof STATE_LABEL {
  if (row.status === 'past_due') return 'past_due'
  if (row.pro_now) return row.status === 'canceled' ? 'canceled_pro' : 'subscribed'
  return 'ended'
}

export function summarize({ subscriptions, grants }: Pick<Payload, 'subscriptions' | 'grants'>) {
  const pro = subscriptions.filter((row) => row.pro_now)
  const inState = (state: keyof typeof STATE_LABEL) => subscriptions.filter((row) => subscriptionState(row) === state).length
  return {
    proNow: pro.length, proNowOutside: pro.filter((row) => !row.is_team).length,
    subscribed: inState('subscribed'), canceledPro: inState('canceled_pro'), pastDue: inState('past_due'), ended: inState('ended'),
    grantsActive: grants.filter((grant) => grant.state === 'active').length, grantsScheduled: grants.filter((grant) => grant.state === 'scheduled').length,
  }
}

/** 지금 Pro 인 구독, 결제 실패, 끝난 것 순. 같은 묶음 안에서는 최근 구독 순. */
export const sortSubscriptions = (rows: Subscriber[]): Subscriber[] => rows.toSorted((a, b) =>
  STATES.indexOf(subscriptionState(a)) - STATES.indexOf(subscriptionState(b)) || b.subscribed_at.localeCompare(a.subscribed_at))
