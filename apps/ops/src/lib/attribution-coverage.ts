/**
 * 가입마다 유입 출처가 남았는지, 안 남았으면 왜인지(SOMA-643). 앱 가입은 기록 있음 → 가입 미완료 → 서버 조회 중 → 옛 앱 →
 * 진짜 누락 차례로 가르고, 웹은 기록 있음과 없음만 가른다(꼬리표 없는 웹 방문은 문제가 아니다).
 * signup_client 같은 새 칸이 없는 옛 스냅샷도 그려야 하므로, 칸이 없으면 미완료나 옛 앱이라고 단정하지 않는다.
 */
import { by, text, type Row } from './rows'
import { dateOf, type Person } from './signups'

/** 귀속을 보내는 첫 앱 버전. 10/7 빌드부터 실렸고, 운영 기록도 10/8 가입부터 쌓이기 시작했다. */
export const ATTRIBUTION_MIN_APP_VERSION = '0.1.3'
const versionOrder = new Intl.Collator('en', { numeric: true }) // 비교할 때마다 새로 만들면 느리다

type RecordedVia = 'app' | 'server' | 'web'
type Coverage = { bucket: 'recorded' | 'incomplete' | 'pending' | 'old_app' | 'missing' | 'web_unrecorded'; estimated?: boolean; via?: RecordedVia }

/** `app/0.1.4` → [0,1,4]. 앱 버전이 아니거나 읽을 수 없으면 null. */
export function parseAppClient(client: unknown): number[] | null {
  const version = /^app\/(\d+(?:\.\d+)*)$/.exec(text(client) ?? '')?.[1]
  return version ? version.split('.').map(Number) : null
}

/** 출처를 적은 쪽. 그 칸이 없는 옛 줄은 앱(웹 UTM 은 웹)이 적은 것이다. */
export const recordedViaOf = (origin: Row): RecordedVia =>
  ['app', 'server', 'web'].includes(origin.recorded_via) ? origin.recorded_via : origin.source === 'web_utm' ? 'web' : 'app'

export function classifyCoverage(row: Row, origin: Row | undefined, isApp: boolean): Coverage {
  if (origin) return { bucket: 'recorded', via: recordedViaOf(origin) }
  if (!isApp) return { bucket: 'web_unrecorded' }
  if (row.experience === null && Array.isArray(row.directions) && !row.directions.length) return { bucket: 'incomplete' }
  if (row.airbridge_lookup_pending === true) return { bucket: 'pending' }
  // 앱 버전 기록이 없으면, 귀속과 함께 나간 질문에 답한 행이 없는지로 옛 앱을 짐작한다.
  const version = parseAppClient(row.signup_client)?.join('.')
  const old = version ? versionOrder.compare(version, ATTRIBUTION_MIN_APP_VERSION) < 0 : row.discovery_answered === false
  return old ? { bucket: 'old_app', estimated: !version } : { bucket: 'missing' }
}

const inBucket = (people: Person[], bucket: Coverage['bucket']) => people.filter((person) => person.coverage.bucket === bucket)

/** 출처 기록 현황. 기록률의 분모는 가입 미완료를 뺀 수이고, 문제로 볼 숫자는 missing 뿐이다. */
export function coverageOf(people: Person[]) {
  const recorded = inBucket(people, 'recorded'), oldApp = inBucket(people, 'old_app'), incomplete = inBucket(people, 'incomplete').length
  const split = (rows: Person[]) => {
    const identified = rows.filter((person) => person.coverage.identified).length
    return { identified, unattributed: rows.length - identified }
  }
  const via = (name: RecordedVia) => split(recorded.filter((person) => person.coverage.via === name))
  return {
    recorded: recorded.length, ...split(recorded), recordedVia: { app: via('app'), server: via('server'), web: via('web') },
    incomplete, oldApp: oldApp.length, oldAppEstimated: oldApp.filter((person) => person.coverage.estimated).length,
    pending: inBucket(people, 'pending').length, missing: inBucket(people, 'missing').length,
    webUnrecorded: inBucket(people, 'web_unrecorded').length, denominator: people.length - incomplete,
  }
}

/** 가입일마다 새 앱 가입(옛 앱과 미완료를 뺀 앱 가입) 가운데 진짜 누락이 몇인가. */
export function missingByDay(people: Person[]) {
  const newApp = people.filter(({ platform, coverage }) => platform !== '웹' && !['incomplete', 'old_app'].includes(coverage.bucket))
  return [...Map.groupBy(newApp, (person) => person.day)].map(([day, group]) => ({
    date: dateOf(day), newApp: group.length, pending: inBucket(group, 'pending').length, missing: inBucket(group, 'missing').length,
  })).sort(by((day) => day.date))
}
