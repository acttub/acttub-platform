/** 유입 화면의 숫자: 온 곳마다 어디까지 갔나, 처음 알게 된 곳, 광고에 쓴 돈과 가입, 우리 글. */
import { addDays, kstDate } from './days'
import { discoveryWord } from './discovery-answers'
import { deriveNaverAds, naverState } from './naver-ads'
import { at, by, countEach, list, sum, sumKnown, text, type Row } from './rows'
import { dateOf, type Person } from './signups'
import { dataOf, num, type SnapshotLike } from './snapshot'
import { comeBack } from './usage'

type Span = { from: string; to: string }

/** 링크와 앱 설치 기록에 적히는 이름. 여러 이름이 같은 곳을 가리킨다. */
const PLACES: Record<string, string> = {
  instagram: '인스타그램', ig: '인스타그램', facebook: '페이스북', fb: '페이스북', meta: '메타', threads: '스레드', x: 'X', twitter: 'X', naver: '네이버', google: '구글', 'google.adwords': '구글',
  youtube: '유튜브', kakao: '카카오톡', kakaotalk: '카카오톡', filmmakers: '필름메이커스', email: '메일', newsletter: '메일', acttub_web: '액터브 웹', other: '그 밖의 링크',
}
const META = ['인스타그램', '페이스북', '메타']
const PAID = ['paid_social', 'paid', 'cpc', 'ppc', 'paid_search', 'display']
/** 늘 광고인 이름. 나머지는 링크에 유료라고 적힌 것만 광고로 본다. 인스타그램에서 왔다는 것만으로는 광고가 아니다. */
const ALWAYS_PAID = ['facebook.business', 'restricted', 'google.adwords']
export const UNKNOWN_PLACE = '모름'
export type Place = { name: string; ad: 'meta' | 'naver' | 'other' | null }

export function placeOf(origin: Row | null): Place {
  const channel = text(origin?.channel)?.toLowerCase() ?? 'unattributed', medium = text(origin?.medium)?.toLowerCase() ?? ''
  if (channel === 'unattributed') return { name: UNKNOWN_PLACE, ad: null }
  const place = medium === 'email' ? '메일' : ALWAYS_PAID.includes(channel) && channel !== 'google.adwords' ? '메타' : PLACES[channel] ?? channel
  if (!PAID.includes(medium) && !ALWAYS_PAID.includes(channel)) return { name: place === '인스타그램' ? '인스타그램 우리 글' : place, ad: null }
  return META.includes(place) ? { name: '메타 광고', ad: 'meta' } : place === '네이버' ? { name: '네이버 검색 광고', ad: 'naver' } : { name: `${place} 광고`, ad: 'other' }
}

export type Arrival = Person & { place: Place }
export const arrivals = (people: Person[]): Arrival[] => people.map((person) => ({ ...person, place: placeOf(person.origin) }))

const went = (people: Person[], today: string) => { const { signup, started, again } = comeBack(people, today); return { signup, started, again } }
const groups = (people: Arrival[], keyOf: (person: Arrival) => string, today: string) =>
  [...Map.groupBy(people, keyOf).values()].map((own) => ({ own, ...went(own, today) })).sort(by((row) => -row.signup))

/** 온 곳마다 한 줄. 모르는 것은 맨 아래다. */
export const byPlace = (people: Arrival[], today: string) =>
  groups(people, (person) => person.place.name, today).map(({ own, ...counts }) => ({ name: own[0].place.name, ...counts })).sort(by((row) => Number(row.name === UNKNOWN_PLACE)))

/** 이름을 붙인 링크마다 한 줄. 광고 이름은 광고 탭에서 본다. */
export const byLink = (people: Arrival[], today: string) =>
  groups(people.filter(({ place, origin }) => !place.ad && place.name !== UNKNOWN_PLACE && text(origin?.campaign)), ({ place, origin }) => JSON.stringify([place.name, origin!.campaign]), today)
    .map(({ own, ...counts }) => ({ name: String(own[0].origin!.campaign), place: own[0].place.name, ...counts }))

/** 가입할 때 직접 고른 답. 앱 가입만 묻는다. 아무도 묻지 않았으면 null 이다. */
export function firstHeard(people: Person[]) {
  if (!people.some((person) => 'discovery_answered' in person.row)) return null
  const answers = people.flatMap(({ row }) => (row.discovery_answered === true && discoveryWord(text(row.discovery_source))) || [])
  return { answered: answers.length, rows: countEach(answers).sort(by(([name, count]) => (name === '그 밖' ? 1 : -count))) }
}

/** 수집기가 주는 날마다의 돈은 메타 28일, 네이버 14일치다. 그보다 오래된 날이 끼면 모르는 것(null)이다. */
const DAYS_SENT = { meta: 28, naver: 14 }
function spentIn(snapshot: SnapshotLike, key: 'meta' | 'naver', span: Span): number | null {
  const data = dataOf(snapshot, key === 'meta' ? 'ads' : 'naver_ads')
  const last = kstDate(data?.fetched_at ?? snapshot.generated_at)
  if (!data || data.daily_error || !last || span.from < addDays(last, 1 - DAYS_SENT[key])) return null
  return sum(list(data.daily).filter((day) => day.date >= span.from && day.date <= span.to).map((day) => Number(day[key === 'meta' ? 'spend' : 'cost']) || 0))
}

/** 그 기간에 광고에 쓴 돈과 광고로 온 사람. 한 명에 든 돈은 쓴 돈을 아는 광고만 놓고 나눈다. */
export function adMoney(snapshot: SnapshotLike, people: Arrival[] | null, span: Span, today: string) {
  const spent = { meta: spentIn(snapshot, 'meta', span), naver: spentIn(snapshot, 'naver', span) }
  const money = sumKnown(Object.values(spent))
  const paid = people?.filter((person) => person.place.ad)
  const known = paid?.filter(({ place }) => place.ad && place.ad !== 'other' && spent[place.ad] !== null) ?? []
  const again = known.length ? comeBack(known, today).again : 0
  return {
    spent: money, missing: (['meta', 'naver'] as const).filter((key) => spent[key] === null).map((key) => ({ meta: '메타', naver: '네이버' })[key]),
    joined: paid?.length ?? null, again, perJoin: money !== null && known.length ? money / known.length : null, perAgain: money !== null && again ? money / again : null,
  }
}

/** 광고 이름은 게시물 본문 첫 줄이라 줄바꿈이 들어 있다. 앞의 「Instagram 게시물:」은 모두 같아 폭만 먹으므로 뗀다. */
const clean = (value: unknown): string => String(value ?? '').replace(/\s+/g, ' ').replace(/^Instagram 게시물:\s*/, '').trim()
/** 가입에 광고 이름이 붙기 시작한 날. 그 전에 만든 광고는 한 명에 든 돈을 셈하지 않는다. */
const NAMED_SINCE = '2026-10-07'
const ON = '켜짐'
/**
 * 메타 광고의 상태. 메타는 기간이 끝나도 ACTIVE 로 남겨 두므로(2026-08-01 실측) 일정을 먼저 본다. 「준비 중」을 따로 알려 주지
 * 않아, 켜졌는데 한 번도 안 보였으면 안 나갔다고만 적는다.
 */
function metaState(ad: Row): string {
  if (at(ad.end_time) <= Date.now()) return '끝남'
  if (at(ad.start_time) > Date.now()) return '곧 시작'
  const status = text(ad.effective_status) ?? ''
  if (['PENDING_REVIEW', 'IN_PROCESS', 'PREAPPROVED'].includes(status)) return '검사 중'
  return status !== 'ACTIVE' ? '멈춤' : Number(ad.impressions) > 0 ? ON : '아직 안 나감'
}

/**
 * 광고마다 한 줄. 광고 하나에 쓴 돈은 최근 7일과 켠 뒤 모두, 두 가지만 온다. 지난 7일을 고르면 7일 값을, 다른 기간이면 그 사이에 나간
 * 광고의 켠 뒤 모두를 쓴다. 가입도 같은 날들로 센다. 가입에 적힌 캠페인과 소재 이름이 메타의 이름과 같은 것끼리 잇는다.
 */
export function adRows(snapshot: SnapshotLike, all: Arrival[] | null, span: Span, week: boolean, past: boolean, today: string) {
  const ads = dataOf(snapshot, 'ads'), naver = deriveNaverAds(snapshot.sections.naver_ads)
  const window = ads?.basis?.window_7d, recent = week && !past
  const days: Span | null = !recent ? null : text(window?.date_start) && text(window?.date_stop) ? { from: window.date_start, to: window.date_stop } : span
  const people = all?.filter((person) => !days || (dateOf(person.day) >= days.from && dateOf(person.day) <= days.to))
  const keyOf = (campaign: unknown, name: unknown) => JSON.stringify([clean(campaign), clean(name)])
  const meta = Map.groupBy(people?.filter((person) => person.place.ad === 'meta') ?? [], ({ origin }) => keyOf(origin!.campaign, origin!.ad_creative))
  const line = (own: Arrival[], money: number | null, fair = true) => {
    const counts = people ? went(own, today) : { signup: null, again: null }
    return { spent: money, joined: counts.signup, again: counts.again, perJoin: fair && money && counts.signup ? money / counts.signup : null }
  }
  // 이름이 같은 메타 광고는 가입을 가를 수 없어 한 줄로 합친다.
  const rows = [...Map.groupBy(list(ads?.ads), (ad) => keyOf(ad.campaign_name, ad.ad_name))].map(([key, same]) => {
    const states = same.map(metaState), started = same.map((ad) => kstDate(ad.start_time ?? ad.created_time) ?? '').sort()[0]
    const total = (name: string) => sumKnown(same.map((ad) => ad[recent ? `${name}_7d` : name]))
    const state = states.includes(ON) ? ON : states[0]
    const ran = same.some((ad) => (kstDate(ad.start_time ?? ad.created_time) ?? '') <= span.to && (kstDate(ad.end_time) ?? '9999') >= span.from)
    const active = state === ON || (week ? (sumKnown(same.map((ad) => ad.spend_7d)) ?? 0) > 0 : ran && (sumKnown(same.map((ad) => ad.spend)) ?? 0) > 0)
    return {
      name: clean(same[0].ad_name) || '이름 없는 광고', where: ['메타', clean(same[0].campaign_name)].filter(Boolean).join(' · '), state, href: text(same[0].permalink),
      clicks: total('link_clicks'), ...line((meta.get(key) ?? []).filter((person) => recent || dateOf(person.day) >= started), total('spend'), recent || started >= NAMED_SINCE), active,
    }
  })
  if (naver.ok && naver.campaigns.length) {
    const sent = recent ? naver.daily.filter((day) => day.date >= days!.from && day.date <= days!.to) : null
    const states = naver.campaigns.map(naverState), state = [ON, '검사 중'].find((each) => states.some((own) => own === each)) ?? '멈춤'
    const since = naver.window.since, own = people?.filter((person) => person.place.ad === 'naver' && (sent || !since || dateOf(person.day) >= since)) ?? []
    rows.push({
      name: naver.campaigns.length === 1 ? naver.campaigns[0].name : `검색 광고 ${naver.campaigns.length}개`, where: sent ? '네이버 검색' : '네이버 검색 · 최근 30일', state, href: null,
      clicks: sent ? sum(sent.map((day) => day.clicks)) : naver.totals.clicks, ...line(own, sent ? sum(sent.map((day) => day.cost)) : naver.totals.cost), active: state === ON || sum(naver.daily.filter((day) => day.date >= span.from && day.date <= span.to).map((day) => day.cost)) > 0,
    })
  }
  const known = new Set(list(ads?.ads).map((ad) => keyOf(ad.campaign_name, ad.ad_name)))
  return {
    ready: !!ads || naver.ok, days,
    rows: rows.filter((row) => row.active !== past).sort(by((row) => -(row.spent ?? 0))),
    others: rows.filter((row) => row.active === past).length,
    /** 메타 광고로 왔지만 어느 광고인지 적히지 않은 사람. 아이폰은 이름을 가리는 일이 많다. */
    unnamed: past ? 0 : sum([...meta].map(([key, own]) => (known.has(key) ? 0 : own.length))),
  }
}

export const WHERE = { instagram: '인스타그램', threads: '스레드', x: 'X' }
/** 우리가 올린 글을 새것부터. 수는 올린 뒤 지금까지 쌓인 것이다. */
export function ourPosts(snapshot: SnapshotLike) {
  // 이번에 못 모았어도 전에 모은 글이 들어 있으면 보인다.
  const data = (name: string): Row => snapshot.sections[name]?.data ?? {}, read = (name: string) => !!dataOf(snapshot, name)
  const { threads, x } = data('social'), instagram = data('instagram_organic')
  const post = (where: keyof typeof WHERE, words: unknown, row: Row, views: unknown, likes: unknown, comments: unknown) =>
    ({ where, words: String(words ?? '').split('\n')[0].trim() || '(글 없이 올림)', href: text(row.permalink), views: num(views), likes: num(likes), comments: num(comments), at: text(row.posted_at) })
  return {
    posts: [
      ...list(instagram.posts).map((row) => post('instagram', row.caption, row, row.insights?.views, row.likes, row.comments)),
      ...list(threads?.posts).map(({ metrics: own, ...row }) => post('threads', row.head, row, own?.views, own?.likes, own?.replies)),
      ...list(x?.posts).map(({ metrics: own, ...row }) => post('x', row.head, row, own?.impression_count, own?.like_count, own?.reply_count)),
    ].filter((row) => row.at).sort(by((row) => -at(row.at))),
    followers: num(instagram.account?.followers),
    ready: read('instagram_organic') || read('social'),
    failed: [!read('instagram_organic') && '인스타그램', !read('social') && '스레드와 X'].filter((name) => typeof name === 'string'),
  }
}
