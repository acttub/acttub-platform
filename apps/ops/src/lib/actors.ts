/**
 * 배우 한 사람씩. 가입 원장과 이용 기록에 이름, 구독, 자문단을 붙인다. 이름과 구독은 볼 때만 받고 저장본에 남기지 않는다.
 * 팀 계정은 가입 원장에 없어 코칭 기록만 안다. 숫자로 세지 않고 따로 고를 때만 보인다.
 */
import { addDays } from './days'
import { discoveryWord } from './discovery-answers'
import { readSnapshot } from './ops-data'
import { lastDay } from './period'
import { actorNumber, loadPeople } from './people'
import { teamActorsJson } from './private-data'
import { at, by, list, text } from './rows'
import { load } from './schema'
import { sharedRead } from './shared-read'
import { dataOf } from './snapshot'
import { isPro, readSubscribers, subscriptionState } from './subscribers'
import { FEATURES, usesOf, within, type Use } from './uses'
import { dateWord, josa, whenWord } from './words'

export type Actor = {
  /** 가명 8자리. 화면 주소에 쓴다. */
  code: string
  name: string | null
  /** 이름, 없으면 「배우 3f9a」. */
  label: string
  plan: 'pro' | 'past_due' | null
  advisor: boolean
  team: boolean
  /** iPhone · 안드로이드 · 웹. 모르면 빈 글이다. */
  device: string
  from: string | null
  signupAt: string | null
  client: string | null
  /** 들어온 날. 오래된 것부터다. */
  days: string[]
  /** 연습. 최근 것부터다. */
  uses: Use[]
  week: Use[]
  before: Use[]
}

const DEVICES: Record<string, string> = { 'iOS 앱': 'iPhone', '안드로이드 앱': '안드로이드' }
export const deviceWord = (platform: unknown, device: unknown): string => (platform === '웹' ? '웹' : DEVICES[String(device)] ?? '')

const TAGS = { pro: 'Pro', past_due: '결제가 안 됨' }
/** 이름 아래 한 줄. 「Pro · iPhone」 「이름 없음 · 웹」. */
export const underName = (actor: Actor): string =>
  [actor.team && '팀', actor.plan && TAGS[actor.plan], actor.advisor && '자문단', !actor.name && '이름 없음', actor.device].filter(Boolean).join(' · ')

/** 누가 Pro 인지는 30초 동안 다시 쓴다. 찾는 동안 글자마다 묻지 않는다. */
const plans = sharedRead(async () => {
  const { subscriptions } = await readSubscribers(5_000)
  return new Map(subscriptions.toReversed().flatMap((row) => {
    const plan = isPro(row) ? 'pro' as const : subscriptionState(row) === 'past_due' ? 'past_due' as const : null
    return plan ? [[row.actor.slice(-8), plan] as const] : []
  }))
}, 30_000)

export async function readActors() {
  const [{ snapshot }, { people, ...errors }, plan] = await Promise.all([readSnapshot(), loadPeople(), load(plans, '구독을 읽지 못했어요.')])
  const core = dataOf(snapshot, 'core')
  const uses = usesOf(snapshot)
  const end = lastDay(snapshot)
  const mine = Map.groupBy(uses ?? [], (use) => use.actor.slice(-8))
  const teamNames = new Map(teamActorsJson().actors.map((row) => [row.actor.trim().toLowerCase().slice(-8), row.who]))

  function build(code: string, row: Record<string, any> = {}, own: Use[] = mine.get(code) ?? []): Actor {
    const actor = `배우 ${code}`, team = teamNames.has(code)
    const name = people.actorNames?.get(actor) ?? (team ? teamNames.get(code)! : null)
    return {
      code, name, label: name ?? actorNumber(actor), team, advisor: people.advisorActors.has(actor), plan: plan.data?.get(code) ?? null,
      device: deviceWord(row.platform ?? own[0]?.platform, row.device ?? own[0]?.device),
      from: row.discovery_answered === true ? discoveryWord(text(row.discovery_source)) : null,
      signupAt: text(row.signup_at), client: text(row.signup_client), days: Array.isArray(row.active_days) ? row.active_days : [],
      uses: own, week: within(own, { from: addDays(end, -6), to: end }), before: within(own, { from: addDays(end, -13), to: addDays(end, -7) }),
    }
  }

  const rows = core && uses && Array.isArray(core.signup_rows) ? list(core.signup_rows) : null
  const actors = rows?.map((row) => build(String(row.actor).slice(-8), row)).sort(by((actor) => -(at(actor.uses[0]?.created_at) || 0), (actor) => -at(actor.signupAt)))
  const talks = Map.groupBy(list(core?.sessions).filter((row) => teamNames.has(String(row.actor).slice(-8))), (row) => String(row.actor).slice(-8))
  const team = [...teamNames.keys()].map((code) => build(code, talks.get(code)?.[0], talks.get(code)?.map((row) => ({
    activity_id: `coaching:${row.practice_session_id}`, feature: 'coaching', created_at: row.created_at, actor: row.actor, signup_at: row.signup_at,
    platform: row.platform, device: row.device, status: row.status, is_team: false,
  } as Use)) ?? []))
  const known = new Map([...(actors ?? []), ...team].map((actor) => [actor.code, actor]))
  return {
    snapshot, core, uses, end, team, ...errors, planError: plan.error,
    /** 팀을 뺀 배우. 최근에 연습한 사람부터다. 가입 원장을 못 받았으면 null 이다. */
    actors: actors ?? null,
    known: (code: string) => known.get(code) ?? null,
    /** 기록에 적힌 가명으로 부른다. 원장에 없어도 이름과 번호로 답한다. */
    who: (actor: string) => known.get(actor.slice(-8)) ?? build(actor.slice(-8)),
  }
}
export type Book = Awaited<ReturnType<typeof readActors>>

export const FILTERS = {
  week: { text: '이번 주 연습함', keep: (actor: Actor) => actor.week.length > 0 },
  pro: { text: 'Pro', keep: (actor: Actor) => actor.plan === 'pro' },
  advisor: { text: '자문단', keep: (actor: Actor) => actor.advisor },
}

const squash = (value: string) => value.replace(/\s+/g, '').toLowerCase()
/** 이름의 일부나 배우 번호의 앞부분으로 찾는다. 「배우 3f9a」라고 적어도 된다. */
export function findActors(actors: Actor[], asked: string): Actor[] {
  const query = squash(asked.trim().replace(/^배우\s*/, ''))
  return query ? actors.filter((actor) => (actor.name && squash(actor.name).includes(query)) || actor.code.startsWith(query)) : actors
}

/** 찾는 칸 아래 후보 한 줄에 적는 말. 「Pro · 오늘 14:12에 리딩」. */
export function candidateNote(actor: Actor, now = Date.now()): string {
  const [last] = actor.uses
  const did = last ? `${whenWord(last.created_at, now)}에 ${FEATURES[last.feature]}` : actor.signupAt ? `${dateWord(actor.signupAt, now)}에 가입 · 아직 연습 없음` : '아직 연습 없음'
  return [actor.team && '팀', actor.plan && TAGS[actor.plan], actor.advisor && '자문단', did].filter(Boolean).join(' · ')
}

/** 마지막으로 온 때. 그날 연습했으면 시각까지 적는다. */
export function lastCame({ uses: [last], days }: Actor, now = Date.now()): string | null {
  const day = days.at(-1)
  if (last && (!day || at(last.created_at) >= Date.parse(`${day}T00:00:00+09:00`))) return whenWord(last.created_at, now)
  return day ? dateWord(`${day}T00:00:00+09:00`, now) : null
}
export const comeWord = (actor: Actor): string => actor.days.length > 1
  ? `가입한 뒤 ${actor.days.length}일 들어왔지만 연습은 하지 않았어요`
  : `가입한 날 ${josa(actor.device === '웹' ? '웹' : '앱', '을', '를')} 한 번 열고 다시 오지 않았어요`
