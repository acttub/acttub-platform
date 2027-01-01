/** 「오늘」의 챙길 일. 네 곳(신고, 문의, 결제, 자료)을 함께 읽고, 한 곳이 실패해도 나머지는 보인다. */
import { adminErrorMessage } from './admin-api'
import { isLate, lateStory, readFeeds, readWarnings } from './feeds'
import { categoryOf, readInquiries, INQUIRY_LIMIT } from './inquiries'
import { readSnapshot } from './ops-data'
import { isHidden, isUrgent, readReports, TARGETS, toCases } from './reports'
import { at, by, countEach } from './rows'
import { readStoredSnapshot } from './snapshot-source'
import { personLabel, readSubscribers, subscriptionState, teamNames } from './subscribers'
import { josa, spanWord, whenWord } from './words'

export type Todo = { icon: string; title: string; detail: string; when?: string; urgent?: boolean; href: string }

const counted = (values: string[]) => countEach(values).map(([name, count]) => `${name} ${count}`).join(', ')

async function reportTodo(now: number): Promise<Todo[]> {
  const { reports, more } = await readReports('received')
  const cases = toCases(reports, now)
  if (!cases.length) return []
  const soonest = cases.toSorted(by((row) => row.due.ms))[0]
  // 같은 종류라도 공개돼 있는 것이 섞이면 몇 건인지로 적는다.
  const kindOf = ({ first }: (typeof cases)[number]) => TARGETS[first.target_type]
  const [hidden, others] = [cases.filter((row) => isHidden(row.first)), cases.filter((row) => !isHidden(row.first))]
  const kinds = [...new Set(hidden.map(kindOf))]
  const mixed = others.some((row) => kinds.includes(kindOf(row)))
  return [{
    icon: 'flag', title: `신고 ${cases.length}건${more ? ' 넘게' : '이'} 판정을 기다려요`, urgent: isUrgent(soonest), href: '/ops/reports',
    detail: [counted(cases.map(kindOf)), hidden.length && `${mixed ? `${hidden.length}건은` : josa(kinds.join(', '), '은', '는')} 지금 가려져 있어요`].filter(Boolean).join(' · '),
    when: soonest.due.ms > 0 ? `${spanWord(soonest.due.ms)} 안에` : `${spanWord(-soonest.due.ms)} 늦음`,
  }]
}

async function inquiryTodo(now: number): Promise<Todo[]> {
  const rows = await readInquiries('open')
  if (!rows.length) return []
  const oldest = rows.toSorted(by((row) => at(row.created_at)))[0]
  return [{
    icon: 'mail', title: `답하지 않은 문의 ${rows.length}건${rows.length >= INQUIRY_LIMIT ? ' 넘게' : ''}`, href: '/ops/inquiries',
    detail: `${counted(rows.map((row) => categoryOf(row.category)))} · 가장 오래된 것은 ${whenWord(oldest.created_at, now)}`,
    when: `${spanWord(now - at(oldest.created_at))} 지남`,
  }]
}

async function paymentTodo(): Promise<Todo[]> {
  const rows = (await readSubscribers(5_000)).subscriptions.filter((row) => subscriptionState(row) === 'past_due')
  if (!rows.length) return []
  const names = teamNames()
  const [first] = rows
  return [{
    icon: 'card', title: `결제가 안 된 구독 ${rows.length}건`, href: '/ops/subscribers?tab=failed',
    detail: `${personLabel(first, names)}${rows.length > 1 ? ` 말고 ${rows.length - 1}명 더` : ''} · ${first.pro_now ? '다시 결제해 보는 동안 Pro는 그대로예요' : '지금은 Pro가 아니에요'}`,
  }]
}

async function feedTodos(now: number): Promise<Todo[]> {
  const [{ snapshot, snapshotStale }, stored] = await Promise.all([readSnapshot(), readStoredSnapshot().catch(() => null)])
  if (snapshotStale !== null) return [{ icon: 'device', title: '모아 둔 자료를 읽지 못했어요', detail: '유입과 광고, 의견 숫자가 비어 있어요', href: '/ops/system' }]
  const late = readFeeds(snapshot, stored?.sections.core?.data?.as_of ?? null, now).filter(isLate)
  const story = late.length ? lateStory(late, now) : null
  return [
    ...(story ? [{ icon: 'device', href: '/ops/system', title: story.title, detail: late.length > 1 ? late.map((feed) => feed.name).join(', ') : story.detail.replace(/\.$/, ''), when: story.since ? `${story.since}부터` : undefined }] : []),
    ...readWarnings(snapshot).map((warning) => ({ icon: 'warning', title: warning.title, detail: warning.detail, href: '/ops/system' })),
  ]
}

const SOURCES = [
  { name: '신고', icon: 'flag', href: '/ops/reports', read: reportTodo },
  { name: '문의', icon: 'mail', href: '/ops/inquiries', read: inquiryTodo },
  { name: '결제', icon: 'card', href: '/ops/subscribers', read: paymentTodo },
  { name: '자료', icon: 'device', href: '/ops/system', read: feedTodos },
]

export async function readTodos(now = Date.now()): Promise<{ todos: Todo[]; failed: Todo[] }> {
  const read = await Promise.allSettled(SOURCES.map((source) => source.read(now)))
  return {
    todos: read.flatMap((result) => (result.status === 'fulfilled' ? result.value : [])),
    failed: read.flatMap((result, index) => {
      if (result.status === 'fulfilled') return []
      const { name, icon, href } = SOURCES[index]
      return [{ icon, href, title: `${name} 쪽 일을 불러오지 못했어요`, detail: adminErrorMessage(result.reason, '잠시 뒤에 다시 받아 주세요.') }]
    }),
  }
}
