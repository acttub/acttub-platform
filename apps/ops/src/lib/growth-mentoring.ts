/**
 * 그로스 멘토링 기준선. 지정한 기간(KST 날짜, 양끝 포함)에 가입한 사람들을 멘토님 질문 순서로 정리한다.
 * ① 유입: Meta 광고별 성과, 출처별 이후 행동 ② 가입 뒤 어디까지 갔나(플랫폼별, 주별) ③ 종합 재이용
 * ④ 누가 다시 오나: 가입 때 고른 연기 경력·목표·방향별
 */
import { coverageOf } from './attribution-coverage'
import { mondayOf } from './cohorts'
import { DAY, addDays, kstDate } from './days'
import { by, countEach, list, sum, text, type Row } from './rows'
import { FEATURE_LABELS, byPlatform, bySource, dateOf, noLedger, signups, tally } from './signups'

export const MENTORING_DEFAULT_FROM = '2026-09-14'
export const MENTORING_STEP_LABELS = {
  signup: '가입',
  started: '종합 첫 이용',
  uploaded: '영상 업로드',
  coachStarted: '코칭 시작',
  coachCompleted: '코칭 완료',
  completed: '종합 완료',
  repeated2: '종합 2회 이상',
  repeated3: '종합 3회 이상',
  returned: '종합 다른 날 재이용',
}
export type MentoringStep = keyof typeof MENTORING_STEP_LABELS
const STEPS = Object.keys(MENTORING_STEP_LABELS) as MentoringStep[]

/** 가입 화면(A0.2)의 선택지와 순서 그대로다. */
const PROFILE_LABELS = {
  experience: { before_start: '입문 전', exam_prep: '입시생', under_1y: '1년 미만', y1_to_3: '1–3년', y3_to_5: '3–5년', over_5y: '5년 이상' },
  goal: { hobby: '취미', audition: '공연·오디션', professional: '전문 배우' },
  direction: { media: '매체', stage: '무대' },
}
type Axis = keyof typeof PROFILE_LABELS
/** 프로필 행이 없는 가입(게스트 등)과, 프로필은 있는데 그 칸만 비어 있는 가입을 구분한다. */
const PROFILE_NONE = '프로필 없음', PROFILE_BLANK = '고르지 않음'
const PROFILE_ORDER = [...Object.values(PROFILE_LABELS).flatMap((labels) => Object.values(labels)), '매체+무대']

const validDay = (day: string | null) => (day && /^\d{4}-\d{2}-\d{2}$/.test(day) && kstDate(`${day}T00:00:00Z`) ? day : null)

/** 주소 ?from=YYYY-MM-DD&to=YYYY-MM-DD. 비거나 틀리면 9/14 ~ 오늘(KST). 미래는 오늘로 자르고, 뒤집히면 바로잡는다. */
export function parseMentoringRange(from: string | null, to: string | null, asOfMs: number) {
  const today = kstDate(asOfMs)!
  const [first, last] = [validDay(from) ?? MENTORING_DEFAULT_FROM, validDay(to) ?? today].sort().map((day) => (day > today ? today : day))
  return { from: first, to: last, today }
}

/** 가입 때 고른 것을 화면 말로. 방향은 둘 다 고를 수 있어 조합 하나를 한 묶음으로 센다(그래야 묶음의 합이 가입 수와 같다). */
function profileOf(row: Row): Record<Axis, string> {
  const chosen = (axis: Axis, values: unknown) => {
    const labels: Record<string, string> = PROFILE_LABELS[axis], order = Object.keys(labels)
    const picked = [values].flat().map(text).filter((value) => value !== null)
    return [...new Set(picked)].sort(by((value) => order.indexOf(value) + 1 || 99)).map((value) => labels[value] ?? value).join('+')
  }
  const experience = chosen('experience', row.experience), goal = chosen('goal', row.goal), direction = chosen('direction', row.directions)
  const blank = experience || goal || direction ? PROFILE_BLANK : PROFILE_NONE
  return { experience: experience || blank, goal: goal || blank, direction: direction || blank }
}

export function deriveMentoringReport(core: Row | null, range: { from: string; to: string; asOfMs: number }) {
  const missing = noLedger(core, ['signup_rows', 'activity_rows'])
  if (missing) return missing
  const { from, to, asOfMs } = range, people = signups(core, range).map((person) => ({ ...person, profile: profileOf(person.row) }))
  const users = people.filter((person) => person.uses.length)
  const rowsBy = (keyOf: (person: (typeof people)[number]) => string) => [...Map.groupBy(people, keyOf)].map(([key, group]) => ({ key, counts: tally(group, STEPS) }))
  // 화면의 선택지 순서로 놓고, 모르는 값, 고르지 않음, 프로필 없음을 그 뒤에 둔다.
  const profileRows = (axis: Axis) => rowsBy((person) => person.profile[axis])
    .sort(by(({ key }) => [PROFILE_BLANK, PROFILE_NONE].indexOf(key), ({ key }) => PROFILE_ORDER.indexOf(key) + 1 || 99, ({ key }) => key))
  const order = Object.keys(FEATURE_LABELS), labelOf = (feature: string) => FEATURE_LABELS[feature] ?? feature
  const mixes = users.filter((person) => person.uses.length >= 2)
    .map((person) => [...new Set(person.uses.map((use) => use.feature))].sort(by((feature) => order.indexOf(feature))).map(labelOf).join('+'))
  return {
    status: 'ready' as const, from, to,
    total: { key: '전체', counts: tally(people, STEPS) },
    byPlatform: byPlatform(people, STEPS),
    /** 월요일에 시작하는 주. 기간에 다 들지 않는 주는 partial 이다. */
    weekly: rowsBy(({ day }) => mondayOf(dateOf(day))).sort(by((week) => week.key)).map((week) => {
      const sunday = addDays(week.key, 6), start = week.key < from ? from : week.key, end = sunday > to ? to : sunday
      return { ...week, start, end, partial: start !== week.key || end !== sunday }
    }),
    firstFeature: countEach(users.map((person) => labelOf(person.uses[0].feature))).map(([feature, users]) => ({ feature, users })),
    repeatMix: countEach(mixes.sort(by((label) => label))).map(([label, users]) => ({ label, users })),
    /** 처음 끝낸 뒤 며칠 안에 다시 썼나. 그만큼 지난 사람만 분모(eligible)에 넣는다. */
    retention: [7, 14].map((days) => {
      const later = users.flatMap(({ uses }) => {
        const first = uses.find((use) => use.done), end = (first?.at ?? asOfMs) + days * DAY
        return first && end <= asOfMs ? [uses.filter((use) => use !== first && use.at >= first.at && use.at <= end).map((use) => use.day > first.day)] : []
      })
      return { days, eligible: later.length, repeated: later.filter((uses) => uses.length).length, laterDay: later.filter((uses) => uses.includes(true)).length }
    }),
    coverage: coverageOf(people),
    bySourceCampaign: bySource(people, STEPS, 'source', 'campaign', 'platform'),
    // 구버전 서버는 프로필 칸이 아예 없다. 한 줄이라도 칸이 있으면 새 서버로 본다.
    profile: list(core?.signup_rows).some((row) => 'experience' in row)
      ? {
          status: 'ready' as const, withProfile: people.filter((person) => person.profile.goal !== PROFILE_NONE).length,
          experience: profileRows('experience'), goal: profileRows('goal'), direction: profileRows('direction'),
        }
      : { status: 'unavailable' as const, reason: '운영 API가 아직 가입 프로필(연기 경력·목표·방향)을 주지 않는다' },
  }
}

/**
 * Meta 광고별 성과. 수집본 값은 광고마다 집행 전체 기간 합계라 날짜로 자를 수 없다.
 * 그래서 집행 기간이 고른 기간과 겹치는 광고만 넣고, 화면에 「집행 전체 기간 합계」라고 밝힌다.
 */
export function deriveMentoringAds(data: Row | null, { from, to }: { from: string; to: string }) {
  if (!Array.isArray(data?.ads)) return { status: 'unavailable' as const, reason: 'Meta 광고 수집본이 없다' }
  const per = (part: number, whole: number) => (whole > 0 ? part / whole : null)
  const rows = list(data.ads).map((ad) => {
    const [spend, impressions, clicks, landing, installs] =
      [ad.spend, ad.impressions, ad.link_clicks, ad.landing_page_views, ad.app_installs].map((value) => Number(value) || 0)
    return {
      id: text(ad.ad_id), name: text(ad.ad_name)?.split('\n')[0] ?? '이름 없음', destination: ad.destination_type === 'APP' ? '앱 설치' : '웹 방문',
      start: kstDate(ad.start_time) ?? kstDate(ad.created_time), end: kstDate(ad.end_time),
      spend, impressions, clicks, landing, installs, ctr: per(clicks, impressions), cpc: per(spend, clicks), cpi: per(spend, installs),
    }
  }).filter((ad) => ad.start && ad.start <= to && !(ad.end && ad.end < from) && (ad.spend > 0 || ad.impressions > 0))
    .sort(by((ad) => (ad.destination === '앱 설치' ? 0 : 1), (ad) => ad.start!))
  const totals = ['앱 설치', '웹 방문'].map((destination) => {
    const same = rows.filter((ad) => ad.destination === destination)
    const total = (key: 'spend' | 'impressions' | 'clicks' | 'landing' | 'installs') => sum(same.map((ad) => ad[key]))
    return { destination, ads: same.length, spend: total('spend'), impressions: total('impressions'), clicks: total('clicks'), landing: total('landing'), installs: total('installs') }
  })
  return { status: 'ready' as const, account: text(data.account?.name), rows, totals }
}
export type MentoringReport = ReturnType<typeof deriveMentoringReport>
export type MentoringAds = ReturnType<typeof deriveMentoringAds>
