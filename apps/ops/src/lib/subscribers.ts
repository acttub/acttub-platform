/**
 * /ops/subscribers — 누가 Pro 구독 중인가(SOMA-963).
 *
 * 운영 API `GET /v2/admin/subscribers` 를 볼 때만 부르고, 이름·닉네임은 스냅샷·저장소에 남기지 않는다.
 * 팀 계정은 빼지 않고 표시만 한다. Pro 여부(pro_now)는 서버 판정을 그대로 쓴다.
 */

export interface Subscriber {
  actor: string
  name: string | null
  nickname: string | null
  is_team: boolean
  signed_up_at: string | null
  provider: string
  plan: string
  amount: number
  status: string
  pro_now: boolean
  period_start: string | null
  period_end: string | null
  canceled_at: string | null
  subscribed_at: string
  paid_amount: number
  paid_count: number
}

export interface ProGrant {
  actor: string
  name: string | null
  nickname: string | null
  is_team: boolean
  reason: string
  starts_at: string
  ends_at: string
  state: string
}

export interface LaunchWeek {
  starts_at: string
  ends_at: string
  active_now: boolean
  users: number
  team_users: number
}

export interface SubscribersPayload {
  generated_at: string
  subscriptions: Subscriber[]
  grants: ProGrant[]
  launch_week: LaunchWeek
}

export function parseSubscribers(payload: unknown): SubscribersPayload {
  const body = payload as any
  if (!body || !Array.isArray(body.subscriptions) || !Array.isArray(body.grants) || typeof body.launch_week !== 'object') {
    throw new Error('운영 API subscribers 응답 형식이 예상과 다르다')
  }
  return body as SubscribersPayload
}

/** 사람 표시: 프로필 이름 → 닉네임 → 팀 목록 이름 → 가명. */
export function personLabel(row: { actor: string; name: string | null; nickname: string | null }, teamNames: Map<string, string>): string {
  return row.name || row.nickname || teamNames.get(row.actor) || `배우 ${row.actor}`
}

export function providerLabel(provider: string): string {
  if (provider === 'apple') return '앱스토어'
  if (provider === 'google') return 'Play'
  if (provider === 'toss') return '웹(토스)'
  return provider
}

export type SubscriptionState = 'subscribed' | 'canceled_pro' | 'past_due' | 'ended'

/** 화면 분류. 서버의 pro_now 를 기준으로 한다 — 해지했어도 기간이 남으면 아직 Pro 다. */
export function subscriptionState(row: Pick<Subscriber, 'status' | 'pro_now'>): SubscriptionState {
  if (row.pro_now) return row.status === 'canceled' ? 'canceled_pro' : 'subscribed'
  if (row.status === 'past_due') return 'past_due'
  return 'ended'
}

export const STATE_LABEL: Record<SubscriptionState, string> = {
  subscribed: '구독 중',
  canceled_pro: '해지함 · 기간 끝까지 Pro',
  past_due: '결제 실패 · 재시도 중',
  ended: '끝남',
}

export interface SubscriberSummary {
  proNow: number
  proNowOutside: number
  subscribed: number
  canceledPro: number
  pastDue: number
  ended: number
  grantsActive: number
  grantsScheduled: number
}

export function summarize(data: Pick<SubscribersPayload, 'subscriptions' | 'grants'>): SubscriberSummary {
  const states = data.subscriptions.map((row) => ({ row, state: subscriptionState(row) }))
  return {
    proNow: states.filter((item) => item.row.pro_now).length,
    proNowOutside: states.filter((item) => item.row.pro_now && !item.row.is_team).length,
    subscribed: states.filter((item) => item.state === 'subscribed').length,
    canceledPro: states.filter((item) => item.state === 'canceled_pro').length,
    pastDue: states.filter((item) => item.state === 'past_due').length,
    ended: states.filter((item) => item.state === 'ended').length,
    grantsActive: data.grants.filter((grant) => grant.state === 'active').length,
    grantsScheduled: data.grants.filter((grant) => grant.state === 'scheduled').length,
  }
}

/** 지금 Pro 인 구독을 먼저, 그다음 결제 실패, 끝난 것 순. 같은 묶음 안에서는 최근 구독 순. */
export function sortSubscriptions(rows: Subscriber[]): Subscriber[] {
  const order: Record<SubscriptionState, number> = { subscribed: 0, canceled_pro: 1, past_due: 2, ended: 3 }
  return [...rows].sort((a, b) =>
    order[subscriptionState(a)] - order[subscriptionState(b)]
    || String(b.subscribed_at).localeCompare(String(a.subscribed_at)))
}
