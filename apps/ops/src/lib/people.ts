/** 세션 화면이 사람을 알아보는 이름표: 팀 가명, 자문위원 이름, 프로필 이름. 볼 때만 받고 저장본에 남기지 않는다. */
import { z } from 'astro/zod'
import { teamActors } from './ops-data'
import { advisorsJson } from './private-data'
import { adminRead, alias, load } from './schema'
import { sharedRead } from './shared-read'

export type People = {
  /** 자문위원 가명(「배우 xxxxxxxx」) → 이름. */
  advisorActors: Map<string, string>
  teamActors: Set<string>
  /** 자문위원 목록을 받았는지. 못 받았으면 자문단과 일반을 가르지 않는다. */
  advisorsKnown: boolean
  /** 가명 → 프로필 이름. 못 받으면 이름 검색만 빠진다. */
  actorNames?: Map<string, string>
}
export const UNKNOWN_ADVISOR = '미등록 자문위원'

/** 자문위원 목록(OPS_ADVISORS)의 해시 → 이름. 한 사람이 계정을 여럿 쓸 수 있어 해시도 여럿이다. */
export const advisorNames = (json = advisorsJson()): Map<string, string> => new Map(json.advisors
  .filter((advisor) => advisor.name?.trim())
  .flatMap((advisor) => advisor.hashes.map((hash) => [hash.trim().toLowerCase(), advisor.name.trim()] as const))
  .filter(([hash]) => /^[0-9a-f]{64}$/.test(hash)))

const advisorShape = z.object({ actors: z.array(z.object({ actor: alias, advisor_hash: z.string() })) })
/** 표에 없는 해시는 「미등록 자문위원」으로 남긴다. */
export const advisorActorNames = (payload: z.infer<typeof advisorShape>, names = advisorNames()): Map<string, string> =>
  new Map(payload.actors.map((row) => [`배우 ${row.actor}`, names.get(row.advisor_hash) ?? UNKNOWN_ADVISOR]))
const readAdvisorActors = sharedRead(async () =>
  advisorActorNames(await adminRead('/advisor-actors', advisorShape, { subject: '자문위원 이름표' })), 60_000)

const nameShape = z.object({ actors: z.array(z.object({ actor: z.string(), name: z.string().nullish() })) })
export const actorNames = (payload: z.infer<typeof nameShape>): Map<string, string> => new Map(payload.actors
  .filter((row) => /^[0-9a-f]{8}$/i.test(row.actor.trim()) && row.name?.trim())
  .map((row) => [`배우 ${row.actor.trim().toLowerCase()}`, row.name!.trim()]))

/** 이름이 없는 배우는 번호 앞 네 자리로 부른다. 「배우 3f9a」 */
export const actorNumber = (actor: string): string => `배우 ${actor.slice(-8).slice(0, 4)}`

/** 이름 표는 60초 동안 다시 쓴다. */
export const readActorNames = sharedRead(async () => actorNames(await adminRead('/actor-names', nameShape, {
  subject: '이름 표', timeoutMs: 10_000, invalid: '운영 API actor-names 응답에 actors 가 없다',
})), 60_000)

/** 배우를 부르는 말: 프로필 이름, 없으면 번호, 팀 계정이면 「팀」을 붙인다. 이름 표를 못 받아도 번호로 부른다. */
export async function readCaller(): Promise<(actor: string) => string> {
  const names = (await load(readActorNames, '')).data
  const team = new Set(teamActors())
  return (actor) => `${team.has(actor.slice(-8)) ? '팀 · ' : ''}${names?.get(`배우 ${actor.slice(-8)}`) ?? actorNumber(actor)}`
}

/** 이름표 둘은 따로 실패할 수 있다. 실패한 쪽은 비워 두고 까닭을 함께 준다. */
export async function loadPeople({ advisors = true } = {}) {
  const [names, advisorActors] = await Promise.all([
    load(readActorNames, '이름 표를 읽지 못했습니다.'),
    advisors ? load(readAdvisorActors, '자문위원 이름표를 읽지 못했습니다.') : { data: null, error: null },
  ])
  const people: People = {
    advisorActors: advisorActors.data ?? new Map(),
    teamActors: new Set(teamActors().map((actor) => `배우 ${actor}`)),
    advisorsKnown: !advisorActors.error,
    actorNames: names.data ?? new Map(),
  }
  return { people, nameError: names.error, advisorError: advisorActors.error }
}
