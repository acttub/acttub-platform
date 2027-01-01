/**
 * 가입한 사람과 그 뒤의 이용. 유입·그로스·72시간 화면이 모두 이 한 벌로 센다.
 *
 * 운영 API ops-core 의 signup_rows(가입), activity_rows(코칭·리딩·챌린지 이용), signup_attributions(유입 출처)를 가명으로
 * 잇는다. 팀은 서버가 이미 뺐다. 가입 시각은 시 단위, 이용 시각은 분 단위로 뭉개져 있다.
 */
import { classifyCoverage } from './attribution-coverage'
import { DAY, KST } from './days'
import { at, by, list, text, type Row } from './rows'

export const FEATURE_LABELS: Record<string, string> = { reading: '리딩', coaching: '코칭', challenge: '챌린지' }
export const PLATFORMS = ['iOS', 'Android', '웹'] as const
export const SOURCE_UNATTRIBUTED = '미귀속 (Airbridge unattributed)'
export const SOURCE_UNKNOWN = '출처 기록 없음'

/** 가입 기기. 서버가 앱 가입의 기기를 「iOS 앱」과 「안드로이드 앱」으로 준다. */
export const platformOf = ({ platform, device }: Row): (typeof PLATFORMS)[number] =>
  platform !== '앱' && !/^(iOS|안드로이드) 앱$/.test(device) ? '웹' : device?.includes('iOS') ? 'iOS' : 'Android'

/** 웹 UTM(링크에 적힌 경로)과 앱 설치 귀속은 같은 광고 성과로 합치지 않는다. */
function sourceLabel(origin: Row | undefined): string {
  const channel = text(origin?.channel), medium = text(origin?.medium)
  if (!channel) return SOURCE_UNKNOWN
  if (origin?.source === 'web_utm') return `웹 UTM · ${channel}${medium ? ` / ${medium}` : ''}`
  return channel === 'unattributed' ? SOURCE_UNATTRIBUTED : channel
}

/** 원장이 없으면 0명으로 바꾸지 않고 까닭을 돌려준다. */
export function noLedger(core: Row | null, names: string[], hint = '') {
  const name = names.find((key) => !Array.isArray(core?.[key]))
  return name ? { status: 'unavailable' as const, reason: core ? `운영 API가 ${name}를 주지 않았다${hint}` : '운영 DB 데이터를 읽지 못했다' } : null
}

/** 한국 날짜를 1970-01-01 부터 센 날수. 줄이 많아 이 숫자로 견주고 묶고, 보일 때만 dateOf 로 적는다. */
const dayOf = (time: number) => Math.floor((time + KST) / DAY)
export const dateOf = (day: number) => new Date(day * DAY).toISOString().slice(0, 10)

/** 사람마다 이용한 것들. 완료는 리딩을 끝냈거나, 코치 대화를 닫았거나, 챌린지 참여작이 남아 있는 것이다. */
function readUses(core: Row) {
  // 코칭의 status 는 영상 분석 상태라, 대화를 끝냈는지는 세션의 coach_status 로 본다.
  const closed = new Set(list(core.sessions).filter((row) => text(row.coach_status) === 'closed').map((row) => `coaching:${text(row.practice_session_id)}`))
  const uses = list(core.activity_rows).map((row) => {
    const feature = text(row.feature) ?? '기타', status = text(row.status)?.toLowerCase(), time = at(row.created_at)
    const done = feature === 'coaching' ? closed.has(text(row.activity_id) ?? '') : feature === 'reading' ? status === 'completed' : feature === 'challenge' && status !== 'deleted'
    return { actor: text(row.actor), feature, done, at: time, day: dayOf(time), createdAt: text(row.created_at) }
  })
  return Map.groupBy(uses, (use) => use.actor)
}
const kept = new WeakMap<Row, ReturnType<typeof readUses>>()
/** 운영 자료는 1분 동안 같은 것을 여러 화면과 표가 쓰므로, 자료마다 한 번만 묶는다. */
export const usesByActor = (core: Row) => kept.get(core) ?? kept.set(core, readUses(core)).get(core)!

/** 기간(KST 날짜, 양끝 포함) 안에 가입한 사람들. `uses` 는 가입 뒤부터 기준 시각까지 쓴 것만 오래된 순으로 담는다. */
export function signups(core: Row | null, { from = '0000-01-01', to = '9999-12-31', asOfMs }: { from?: string; to?: string; asOfMs: number }, keep = (_row: Row) => true) {
  const allUses = usesByActor(core ?? {})
  const origins = Map.groupBy(list(core?.signup_attributions).filter((row) => text(row.channel)), (row) => text(row.actor))
  const start = at(`${from}T00:00+09:00`), end = Math.min(asOfMs, at(`${to}T23:59:59.999+09:00`))
  const rows = list(core?.signup_rows).map((row) => ({ row, actor: text(row.actor), joined: at(row.signup_at) }))
    .filter(({ row, actor, joined }) => actor && joined >= start && joined <= end && keep(row))
  return [...Map.groupBy(rows, (row) => row.actor)].map(([actor, [{ row, joined }]]) => {
    const uploaded = at(row.first_upload_at)
    const uses = (allUses.get(actor) ?? []).filter((use) => use.at >= joined && use.at <= asOfMs).sort(by((use) => use.at))
    const origin = origins.get(actor)?.[0], source = sourceLabel(origin), platform = platformOf(row)
    return {
      row, at: joined, day: dayOf(joined), platform, uses, uploaded: uploaded >= joined && uploaded <= asOfMs, source, origin: origin ?? null, campaign: text(origin?.campaign),
      coverage: { ...classifyCoverage(row, origin, platform !== '웹'), identified: !!origin && source !== SOURCE_UNATTRIBUTED },
    }
  })
}
export type Person = ReturnType<typeof signups>[number]

/** 단계에 닿았는가. 리딩은 영상 없이 끝나서 단계끼리 포함 관계가 아니므로 늘 가입 대비로 본다. */
const REACHED = {
  signup: () => true,
  started: ({ uses }) => uses.length > 0,
  uploaded: ({ uploaded, uses }) => uploaded || uses.some((use) => use.feature === 'challenge'),
  coachStarted: ({ uses }) => uses.some((use) => use.feature === 'coaching'),
  coachCompleted: ({ uses }) => uses.some((use) => use.feature === 'coaching' && use.done),
  completed: ({ uses }) => uses.some((use) => use.done),
  repeated: ({ uses }) => uses.length >= 2,
  repeated2: ({ uses }) => uses.length >= 2,
  repeated3: ({ uses }) => uses.length >= 3,
  returned: ({ uses }) => uses[0]?.day !== uses.at(-1)?.day,
} satisfies Record<string, (person: Person) => boolean>
export type Step = keyof typeof REACHED

/** 단계마다 몇 명이 닿았는가. */
export const tally = <S extends Step>(people: Person[], steps: readonly S[]) =>
  Object.fromEntries(steps.map((step) => [step, people.filter(REACHED[step]).length])) as Record<S, number>

/** 플랫폼마다 한 줄. 가입이 없는 플랫폼도 0으로 남긴다. */
export const byPlatform = <S extends Step>(people: Person[], steps: readonly S[]) =>
  PLATFORMS.map((key) => ({ key, counts: tally(people.filter((person) => person.platform === key), steps) }))

/** 출처·캠페인·플랫폼 가운데 고른 것이 같은 사람끼리 한 줄. 고른 차례대로 늘어놓고, 출처를 모르는 것은 맨 뒤로 보낸다. */
export const bySource = <S extends Step, K extends 'source' | 'campaign' | 'platform'>(people: Person[], steps: readonly S[], ...keys: K[]) =>
  [...Map.groupBy(people, (person) => JSON.stringify(keys.map((key) => person[key]))).values()]
    .sort(by(
      ([person]) => [SOURCE_UNATTRIBUTED, SOURCE_UNKNOWN].indexOf(person.source),
      ...keys.map((key) => ([person]: Person[]) => key === 'platform' ? PLATFORMS.indexOf(person.platform) : person[key] ?? ''),
    ))
    .map((group) => ({ ...(Object.fromEntries(keys.map((key) => [key, group[0][key]])) as Pick<Person, K>), counts: tally(group, steps) }))
