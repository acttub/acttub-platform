/** 「오늘」의 방금 연습한 배우. 이름과 제목은 볼 때만 받고, 못 받으면 번호와 기능 이름만 적는다. */
import { MAX_SESSIONS, readCoachSessions } from './advisor-sessions'
import { readSnapshot } from './ops-data'
import { actorNumber, readActorNames } from './people'
import { readReadingSessions } from './reading-records'
import { list } from './rows'
import { load } from './schema'
import { dataOf } from './snapshot'
import { FEATURES, usesOf, type Use } from './uses'

const SHOWN = 5
export type Recent = { actor: string; name: string; what: string; at: string; href: string }

const idOf = (use: Use) => use.activity_id.slice(use.feature.length + 1)

/** 배우마다 마지막 한 번만. 기록을 못 읽었으면 null 이다. */
export async function readRecent(): Promise<Recent[] | null> {
  const { snapshot } = await readSnapshot()
  const uses = usesOf(snapshot)
  if (!uses) return null
  const last = [...new Map(uses.toReversed().map((use) => [use.actor, use])).values()]
    .sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at)).slice(0, SHOWN)
  const talks = new Map(list(dataOf(snapshot, 'core')?.sessions).map((row) => [row.practice_session_id, row.coach_session_id]))
  const ids = last.filter((use) => use.feature === 'coaching').map((use) => talks.get(idOf(use))).filter((id) => typeof id === 'string')
  const [names, readings, coached] = await Promise.all([
    load(readActorNames, '이름을 읽지 못했어요.'),
    last.some((use) => use.feature === 'reading') ? load(() => readReadingSessions({ status: 'all', limit: '100' }), '대본 제목을 읽지 못했어요.') : null,
    ids.length ? load(() => readCoachSessions({ limit: MAX_SESSIONS, ids }), '대화를 읽지 못했어요.') : null,
  ])
  const titles = new Map([
    ...(readings?.data?.sessions ?? []).map((row) => [row.id, row.script_title] as const),
    ...(coached?.data ?? []).map((row) => [row.coach_session_id, row.situation] as const),
  ])
  return last.map((use) => {
    const title = titles.get(use.feature === 'coaching' ? talks.get(idOf(use)) : idOf(use))?.split('\n')[0]
    return {
      actor: use.actor, name: names.data?.get(use.actor) ?? actorNumber(use.actor), at: use.created_at, href: `/ops/actors/${use.actor.slice(-8)}`,
      what: use.feature === 'challenge' ? '챌린지 참여' : [FEATURES[use.feature], title].filter(Boolean).join(' · '),
    }
  })
}
