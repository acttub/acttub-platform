/**
 * 화면이 읽는 숫자 한 벌. 수집기의 저장본(snapshot-source.ts)에 운영 DB 에서 바로 센 코어를 얹는다.
 * 이미지에 든 `src/data/ops-snapshot.json` 은 빈 자리표시자라, 저장소를 못 읽으면 화면에 그 사실을 적는다.
 */
import placeholder from '../data/ops-snapshot.json'
import { AdminApiError, adminFetch } from './admin-api'
import { kstDate, kstHm } from './days'
import { env } from './env'
import { teamActorsJson } from './private-data'
import { list } from './rows'
import { sharedRead } from './shared-read'
import { coreClock, dataOf, isCounted } from './snapshot'
import { readStoredSnapshot } from './snapshot-source'
import { fullWhen } from './words'

export type Section = { ok: boolean; error: string | null; error_code?: string; data: Record<string, any> | null }
export type Snapshot = { generated_at: string; sections: Record<string, Section> }

/** 수집기가 내보내야 할 구역. 빠지거나 실패하면 「미연결」 경보가 된다. 수집을 그만둔 구역은 여기서 뺀다. */
export const EXPECTED_SECTIONS = ['core', 'app', 'edge', 'review', 'ai_usage', 'traffic', 'funnel', 'tokens', 'seo']

const aliases = (rows: any[]) => new Set(rows.map((row) => String(row?.actor ?? row ?? '').trim().toLowerCase()))
/** 팀으로 볼 배우 가명 8자리. 게스트는 이메일이 없어 서버 이메일 목록으로 못 거른다. */
export const teamActors = (): string[] => [...aliases(teamActorsJson().actors)].filter((actor) => /^[0-9a-f]{8}$/.test(actor)).sort()

/**
 * 운영 DB 에서 바로 센 코어. 저장본의 코어는 하루 한 번 뜨는 DB 백업(04:00)에서 세어 최대 하루 늦다. SQL 이 무거워(2.5초) 1분에
 * 한 번만 부르고, 5분까지는 직전 값을 바로 쓰며 새 값은 뒤에서 받는다. 얼마나 묵었는지는 화면의 「운영 DB 기준 시각」(`as_of`)에
 * 그대로 나온다.
 */
const countedCore = sharedRead(async () => {
  const core: any = await adminFetch('/ops-core', { subject: '운영 숫자', query: { exclude_actors: teamActors() }, timeoutMs: 10_000 })
  if (!Array.isArray(core?.metrics)) throw new AdminApiError('운영 숫자 응답에 지표가 없습니다.')
  return core as Record<string, any>
}, 60_000, 5 * 60_000)

/** 토큰이 없거나 운영 API 에 아직 이 경로가 없으면(404) null 이다. 그때는 백업 값을 쓰고, 화면의 기준 시각에 「DB 백업」으로 남는다. */
async function readCore(): Promise<Record<string, any> | null> {
  try {
    return env('ACTTUB_ADMIN_TOKEN') ? await countedCore() : null
  } catch (error) {
    if (error instanceof AdminApiError && error.status === 404) return null
    throw error
  }
}

const withCore = (snapshot: Snapshot, core: Section): Snapshot => ({ ...snapshot, sections: { ...snapshot.sections, core } })

const HIDDEN_CORE = {
  ok: false, error: '팀 제외 목록이 백업 집계에 반영되지 않아 코어 지표를 표시하지 않습니다', error_code: 'core_team_actor_exclusion_mismatch', data: null,
}
export const isCoreHidden = ({ sections }: Snapshot): boolean => sections.core.error_code === HIDDEN_CORE.error_code
/** 운영 숫자가 없거나 옛것이면 화면 위에 적을 말. 방금 센 숫자면 null 이다. */
export function coreTrouble(snapshot: Snapshot): string | null {
  const core = dataOf(snapshot, 'core')
  if (isCoreHidden(snapshot)) return '빼야 할 팀 계정이 바뀌어서 모아 둔 숫자를 쓸 수 없어요. 서버가 답하면 다시 보여요.'
  if (!core) return '숫자를 받지 못했어요.'
  return isCounted(core) ? null : `지금 숫자를 받지 못했어요. ${fullWhen(new Date(coreClock(snapshot).asOfMs).toISOString())}에 받은 숫자를 보여 드려요.`
}

/**
 * 저장본의 코어는 저장한 때의 집계라 화면에서 사람을 더 뺄 수 없다. 그때 뺀 팀(`excluded_actors`)이 지금 팀 목록과 똑같을 때만 쓰고,
 * 아니면 숨긴다. 적혀 있지 않은 옛 백업은 아무도 빼지 않은 것이다. 운영 DB 에서 바로 센 코어가 오면 그것이 덮는다.
 */
function hideOtherTeam(snapshot: Snapshot): Snapshot {
  const { data } = snapshot.sections.core
  if (!data) return snapshot
  const { excluded_actors: excluded = [] } = data
  const same = Array.isArray(excluded) && aliases(excluded).symmetricDifference(new Set(teamActors())).size === 0
  return same ? snapshot : withCore(snapshot, HIDDEN_CORE)
}

/** `core: false` 면 운영 DB 숫자를 부르지도 기다리지도 않는다. */
export async function readSnapshot({ core = true } = {}) {
  // 저장본(GitHub)과 코어(운영 API)는 서로를 기다릴 이유가 없어 함께 시작한다.
  const counting = core ? readCore() : null
  counting?.catch(() => {}) // 오류는 아래에서 받는다. 그 전에 실패해도 처리되지 않은 거절로 보지 않게 한다.
  let stored: Snapshot = placeholder
  let snapshotStale: string | null = null
  try {
    const read = await readStoredSnapshot()
    if (read?.sections) stored = read
    else snapshotStale = '저장소 파일 형식이 예상과 다름'
  } catch (error) {
    const { name, message } = error as Error
    snapshotStale = name === 'TimeoutError' ? 'GitHub가 10초 안에 답하지 않음' : message
  }
  // 구역 하나가 빠져도 화면이 통째로 500 이 되지 않게 「미연결」로 채운다.
  const missing = { ok: false, error: '받은 숫자에 이 부분이 없어요.', data: null }
  const filled = Object.fromEntries(EXPECTED_SECTIONS.map((name) => [name, stored.sections[name] ?? missing]))
  let snapshot = hideOtherTeam({ ...stored, sections: { ...stored.sections, ...filled } })
  try {
    const counted = await counting
    if (counted) snapshot = withCore(snapshot, { ok: true, error: null, data: counted })
  } catch (error) {
    // 백업 값을 그대로 쓰고 까닭을 붙인다. 개요의 「지금 확인할 것」에 나온다.
    const { core: backup } = snapshot.sections
    const live_error = (error as Error).message.slice(0, 160)
    if (backup.data) snapshot = withCore(snapshot, { ...backup, data: { ...backup.data, live_error } })
  }
  return { snapshot, snapshotStale }
}

/** 사용자가 닿는 공개 주소(터널·DNS 포함)가 살아 있는지 본다. 내부망(ACTTUB_API_BASE)으로 부르면 터널이 끊겨도 초록이다. */
const DOMAINS = [
  ['보이스 컬러', 'https://voice.acttub.com/'],
  ['내 연기 캐릭터', 'https://acti.acttub.com/'],
  ['링크 허브', 'https://link.acttub.com/'],
  ['나만의 독백', 'https://mono.acttub.com/'],
  ['명대사 월드컵', 'https://pick.acttub.com/'],
  ['이 대사 어느 무대', 'https://stage.acttub.com/'],
  ['대본 리딩', 'https://read.acttub.com/input'],
  ['acttub 코어', 'https://acttub.com/health'],
  ['개인 사이트', 'https://coo001.com/'],
]

async function probe(url: string) {
  const started = performance.now()
  // 1.0 서버는 X-Acttub-Client 없는 /v2 요청을 426(업데이트 안내)으로 돌려보낸다(ClientVersionFilter).
  // /health 와 다른 도메인은 이 헤더를 보지 않으니 늘 붙여도 된다.
  const headers = { 'User-Agent': 'acttub-ops/1', 'X-Acttub-Client': 'ops/1' }
  const answer = await fetch(url, { headers, signal: AbortSignal.timeout(5_000) }).catch((error: Error) => error)
  const ms = Math.round(performance.now() - started)
  return answer instanceof Error ? { ms, status: null, error: answer.message } : { ms, status: answer.status, error: null, response: answer }
}

export async function runLiveProbes() {
  const [{ response, status }, ...domains] = await Promise.all([
    probe('https://acttub.com/v2/consents/documents'),
    ...DOMAINS.map(async ([label, url]) => ({ label, ...(await probe(url)) })),
  ])
  const answer = await response?.json().catch(() => null)
  const documents: { type: string; version: string }[] = list(answer?.documents) as never
  return { domains, consents: { error: status !== 200 || !answer, documents } }
}

export function coreSourceLabel({ source, as_of }: any): string {
  if (source === 'backup') return `백업 덤프 집계${kstDate(as_of) ? ` · ${kstHm(as_of)} 기준` : ''}`
  return source === 'admin-api' ? '운영 API 집계' : '운영 DB 직접 집계'
}

type Probes = { domains: { status: number | null }[]; consents: { error: unknown } }
/** 지금 대응할 이상 신호. 도메인·동의 문서는 바깥 확인을 돌린 화면만 넘긴다. */
export function buildAlarms(snapshot: Snapshot, snapshotStale: string | null, probes?: Probes): string[] {
  const dead = probes?.domains.filter(({ status }) => status !== 200).length
  const [token] = list(dataOf(snapshot, 'tokens')?.items).sort((a, b) => a.days_remaining - b.days_remaining)
  // 누적 실패가 아니라 지금 대응할 최근 24시간 실패만 본다. pending·running 은 도는 중이라 이상이 아니다.
  const failed = list(dataOf(snapshot, 'core')?.operations).filter(({ status, h24 }) => status === 'failed' && h24 > 0)
  return [
    dead && `응답 이상 ${dead}곳`,
    token?.urgent && `${token.name} ${token.days_remaining}일 남음`,
    ...failed.map(({ kind, h24 }) => `AI ${kind} 실패 ${h24}건 (최근 24시간)`),
    probes?.consents.error && '동의 문서 조회 실패',
    snapshotStale !== null && '스냅샷을 저장소에서 못 읽음',
    ...EXPECTED_SECTIONS.filter((name) => !snapshot.sections[name]?.ok).map((name) => `${name} 미연결`),
  ].filter((alarm) => typeof alarm === 'string')
}
