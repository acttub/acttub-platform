/** 「오늘」의 방금 연습한 배우. 이름과 제목은 볼 때만 받고, 못 받으면 번호와 기능 이름만 적는다. */
import { readSnapshot } from './ops-data'
import { actorNumber, readActorNames } from './people'
import { readDetails } from './records'
import { at, by } from './rows'
import { load } from './schema'
import { dataOf } from './snapshot'
import { usesOf } from './uses'

const SHOWN = 5
export type Recent = { actor: string; name: string; what: string; at: string; href: string }

/** 배우마다 마지막 한 번만. 기록을 못 읽었으면 null 이다. */
export async function readRecent(): Promise<Recent[] | null> {
  const { snapshot } = await readSnapshot()
  const uses = usesOf(snapshot)
  if (!uses) return null
  const last = [...new Map(uses.toReversed().map((use) => [use.actor, use])).values()].sort(by((use) => -at(use.created_at))).slice(0, SHOWN)
  const [names, details] = await Promise.all([load(readActorNames, '이름을 읽지 못했어요.'), readDetails(last, dataOf(snapshot, 'core'))])
  return last.map((use) => ({
    actor: use.actor, name: names.data?.get(use.actor) ?? actorNumber(use.actor), at: use.created_at, href: `/ops/actors/${use.actor.slice(-8)}`, what: details.headline(use),
  }))
}
