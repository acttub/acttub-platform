/**
 * 앱 가입 직후 「액터브를 처음 어디서 알게 됐어요?」에 고른 답(SOMA-649)을 같은 기간 앱 가입자로 센다.
 *
 * 배우의 기억이라 Airbridge 설치 귀속과 뜻이 다르다. 합치지 않고, 답마다 Airbridge 쪽에서 무엇으로 잡혔는지를 나란히 세어
 * 귀속이 놓친 몫을 가늠한다. 웹 가입은 이 질문을 받지 않고, 「기타」에 적은 글은 운영 API 가 주지 않는다.
 */
import { sinceOf, type GrowthPeriod } from './growth-funnel'
import { by, countEach, list, text, type Row } from './rows'
import { SOURCE_UNATTRIBUTED, SOURCE_UNKNOWN, noLedger, platformOf, signups, type Person } from './signups'

export const DISCOVERY_SKIPPED = '건너뜀'
const SOURCE_LABELS: Record<string, string> = {
  instagram: '인스타그램',
  naver_search: '네이버 검색',
  google_youtube: '구글·유튜브',
  app_store_search: '앱스토어·플레이스토어 검색',
  friend: '친구·지인 추천',
  academy_school: '연기학원·학교·극단',
  community: '필름메이커스 같은 커뮤니티',
  other: '기타',
}
/** 표와 사실 칸에 적는 짧은 이름. */
const SHORT: Record<string, string> = {
  instagram: '인스타그램', naver_search: '네이버 검색', google_youtube: '구글·유튜브', app_store_search: '스토어 검색', friend: '친구 소개', academy_school: '학원·학교', community: '커뮤니티', other: '그 밖',
}
export const discoveryWord = (source: string | null): string | null => source && (SHORT[source] ?? source)
const INSTAGRAM_LABELS = {
  ad: '광고로',
  official_post: '액터브 계정 게시물',
  other_post: '다른 사람 게시물',
  unknown: '기억 안 나요',
  none: '세부 답 없음',
}
const answerOf = (person: Person) => text(person.row.discovery_source) ?? DISCOVERY_SKIPPED

export function deriveDiscoveryAnswers(core: Row | null, { asOfMs = Date.now(), period = 30 }: { asOfMs?: number; period?: GrowthPeriod } = {}) {
  const missing = noLedger(core, ['signup_rows'])
  if (missing) return missing
  const since = sinceOf(period, asOfMs)
  const people = signups(core, { from: since ?? undefined, asOfMs }, (row) => platformOf(row) !== '웹')
  // 구버전 서버는 칸이 아예 없다. 한 줄이라도 칸이 있으면 새 서버로 본다.
  if (!list(core?.signup_rows).some((row) => 'discovery_answered' in row)) {
    return { status: 'pending' as const, reason: '운영 API가 아직 유입 경로 자기 응답 칸을 주지 않는다(서버 배포 전)', appSignups: people.length }
  }
  const asked = people.filter((person) => person.row.discovery_answered === true), answers = Map.groupBy(asked, answerOf)
  const order = Object.keys(SOURCE_LABELS), skipped = answers.get(DISCOVERY_SKIPPED)?.length ?? 0
  const details = Map.groupBy(answers.get('instagram') ?? [], (person) => text(person.row.discovery_detail) ?? 'none')
  return {
    status: 'ready' as const, since, appSignups: people.length, answered: asked.length - skipped, skipped, notAsked: people.length - asked.length,
    bySource: [...answers].map(([key, group]) => {
      const channels = group.filter((person) => person.coverage.identified).map((person) => person.source)
      return {
        key, label: SOURCE_LABELS[key] ?? key, answers: group.length, identified: channels.length,
        identifiedChannels: countEach(channels.sort((a, b) => a.localeCompare(b))).map(([channel, count]) => ({ channel, count })),
        unattributed: group.filter((person) => person.source === SOURCE_UNATTRIBUTED).length,
        missing: group.filter((person) => person.source === SOURCE_UNKNOWN).length,
      }
    }).sort(by((row) => ['other', DISCOVERY_SKIPPED].indexOf(row.key), (row) => -row.answers, (row) => order.indexOf(row.key))),
    instagramDetails: Object.entries(INSTAGRAM_LABELS).filter(([key]) => details.has(key)).map(([key, label]) => ({ key, label, count: details.get(key)!.length })),
  }
}
