/**
 * 가입한 사람과 그 뒤의 이용. 이용과 유입 화면이 이 한 벌로 센다.
 *
 * 운영 API ops-core 의 signup_rows(가입), activity_rows(코칭·리딩·챌린지 이용), signup_attributions(온 곳)를 가명으로
 * 잇는다. 팀은 서버가 이미 뺐다. 가입 시각은 시 단위, 이용 시각은 분 단위로 뭉개져 있다.
 */
import { DAY, KST } from './days'
import { at, by, list, text, type Row } from './rows'

/** 한국 날짜를 1970-01-01 부터 센 날수. 줄이 많아 이 숫자로 견주고 묶고, 보일 때만 dateOf 로 적는다. */
const dayOf = (time: number) => Math.floor((time + KST) / DAY)
export const dateOf = (day: number) => new Date(day * DAY).toISOString().slice(0, 10)

/** 사람마다 이용한 것들. 완료는 리딩을 끝냈거나, 코치 대화를 닫았거나, 챌린지 참여작이 남아 있는 것이다. */
function readUses(core: Row) {
  // 코칭의 status 는 영상 분석 상태라, 대화를 끝냈는지는 세션의 coach_status 로 본다.
  const closed = new Set(list(core.sessions).filter((row) => text(row.coach_status) === 'closed').map((row) => `coaching:${text(row.practice_session_id)}`))
  const uses = list(core.activity_rows).map((row) => {
    const feature = text(row.feature), status = text(row.status)?.toLowerCase()
    const done = feature === 'coaching' ? closed.has(text(row.activity_id) ?? '') : feature === 'reading' ? status === 'completed' : feature === 'challenge' && status !== 'deleted'
    return { actor: text(row.actor), done, at: at(row.created_at) }
  })
  return Map.groupBy(uses, (use) => use.actor)
}
const kept = new WeakMap<Row, ReturnType<typeof readUses>>()
/** 운영 자료는 1분 동안 같은 것을 여러 화면과 표가 쓰므로, 자료마다 한 번만 묶는다. */
const usesByActor = (core: Row) => kept.get(core) ?? kept.set(core, readUses(core)).get(core)!

/** 기간(KST 날짜, 양끝 포함) 안에 가입한 사람들. `uses` 는 가입 뒤부터 기준 시각까지 쓴 것만 오래된 순으로 담는다. */
export function signups(core: Row | null, { from = '0000-01-01', to = '9999-12-31', asOfMs }: { from?: string; to?: string; asOfMs: number }) {
  const allUses = usesByActor(core ?? {})
  const origins = Map.groupBy(list(core?.signup_attributions).filter((row) => text(row.channel)), (row) => text(row.actor))
  const start = at(`${from}T00:00+09:00`), end = Math.min(asOfMs, at(`${to}T23:59:59.999+09:00`))
  const rows = list(core?.signup_rows).map((row) => ({ row, actor: text(row.actor), joined: at(row.signup_at) }))
    .filter(({ actor, joined }) => actor && joined >= start && joined <= end)
  return [...Map.groupBy(rows, (row) => row.actor)].map(([actor, [{ row, joined }]]) => ({
    row, at: joined, day: dayOf(joined), origin: origins.get(actor)?.[0] ?? null,
    uses: (allUses.get(actor) ?? []).filter((use) => use.at >= joined && use.at <= asOfMs).sort(by((use) => use.at)),
  }))
}
export type Person = ReturnType<typeof signups>[number]
