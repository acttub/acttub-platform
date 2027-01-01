/** 화면이 쓰는 자료가 제때 들어오는지. 「오늘」의 챙길 일과 시스템 화면이 같은 목록을 본다. */
import { adminFetch } from './admin-api'
import type { Snapshot } from './ops-data'
import { at, list } from './rows'
import { coreClock, dataOf, isCounted, num } from './snapshot'
import { readStoreReviews } from './store-reviews'
import { josa, spanWord, whenWord } from './words'

const HOUR = 60 * 60_000
/** 수집기는 15분마다 돈다. 세 번 거르면 멈춘 것으로 본다. */
const COLLECT_LATE = 0.75 * HOUR
/** 백업은 하루 한 번 뜬다. */
const BACKUP_LATE = 30 * HOUR

export type Feed = {
  key: 'core' | 'live' | 'ads' | 'social' | 'reviews' | 'backup'
  name: string
  /** 이 자료를 쓰는 화면. */
  screens: string
  /** 마지막으로 들어온 때. 열 때마다 서버에 묻는 자료는 `live` 다. */
  at: string | 'live' | null
  /** 늦은 만큼(ms). 제때면 0, 언제부터인지 모르면 null 이다. */
  late: number | null
  /** 늦었을 때 그 화면에서 옛것이 되거나 비는 것. */
  effect: string
}
type Source = Pick<Feed, 'key' | 'name' | 'screens' | 'effect'> & { sections: string[] }
const SOURCES: Source[] = [
  { key: 'ads', name: '메타와 네이버 광고', screens: '유입 › 광고', sections: ['ads', 'naver_ads'], effect: '광고 숫자' },
  { key: 'social', name: '우리 글', screens: '유입 › 우리 글', sections: ['social', 'instagram_organic'], effect: '우리 글 숫자' },
]
/** 「지금 다시 받기」로 다시 모을 수 있는 자료인가. 나머지는 열 때마다 읽거나 따로 도는 일이 채운다. */
export const isCollected = ({ key }: Feed): boolean => SOURCES.some((source) => source.key === key)
/** 수집기의 저장본에서 읽는 자료인가. 저장본을 못 읽었으면 늦은 것이 아니라 모르는 것이다. */
export const isStored = (feed: Feed): boolean => isCollected(feed) || feed.key === 'backup'
/** 저장본을 못 읽었을 때의 말. 「오늘」과 시스템 화면이 함께 쓴다. */
export const UNREAD = { title: '모아 둔 자료를 읽지 못했어요', detail: '유입 화면의 광고 숫자와 우리 글 숫자가 비어 있어요' }

/** 구역이 스스로 적은 기준 시각. 없으면 모은 시각을 쓴다. */
const timeOf = (snapshot: Snapshot, name: string): string => {
  const data = snapshot.sections[name]?.data
  return [data?.fetched_at, data?.as_of, data?.today_fetched_at].find((value) => typeof value === 'string') ?? snapshot.generated_at
}

function collected(snapshot: Snapshot, { sections, ...source }: Source, now: number): Feed {
  // 둘 가운데 하나만 모으는 때도 있다. 온 것 하나라도 실패했거나 아무것도 오지 않았으면 늦은 것이다.
  const own = sections.filter((name) => snapshot.sections[name])
  const failed = own.some((name) => !snapshot.sections[name].ok || snapshot.sections[name].data?.stale === true)
  const times = own.filter((name) => snapshot.sections[name].ok).map((name) => timeOf(snapshot, name)).sort()
  const stopped = now - at(snapshot.generated_at) > COLLECT_LATE
  const oldest = times[0] ?? null
  return { ...source, at: oldest, late: failed || stopped || !own.length ? (oldest ? now - at(oldest) : null) : 0 }
}

export function readFeeds(snapshot: Snapshot, backupAt: string | null, now = Date.now()): Feed[] {
  const core = dataOf(snapshot, 'core')
  const clock = coreClock(snapshot)
  return [
    { key: 'core', name: '가입, 연습, 온 곳', screens: '오늘, 배우, 이용, 유입', at: core ? new Date(clock.asOfMs).toISOString() : null, late: isCounted(core) ? 0 : core ? now - clock.asOfMs : null, effect: '숫자' },
    ...SOURCES.map((source) => collected(snapshot, source, now)),
    { key: 'backup', name: 'DB 백업', screens: '—', at: backupAt, late: backupAt && now - at(backupAt) <= BACKUP_LATE ? 0 : backupAt ? now - at(backupAt) : null, effect: '백업 기록' },
  ]
}

/** 열 때마다 바로 읽는 자료가 지금 답하는지. 물어보는 데 시간이 걸려 시스템 화면에서만 본다. */
export async function readLiveFeeds(): Promise<Feed[]> {
  const [answers, { sources }] = await Promise.all([
    adminFetch('/sessions', { subject: '기록', query: { limit: 1 }, timeoutMs: 5_000 }).then(() => true, () => false),
    readStoreReviews(),
  ])
  const read = sources.filter((source) => source.status === 'ok').map((source) => source.fetchedAt).sort()
  return [
    { key: 'live', name: '영상, 대화, 녹음, 구독', screens: '기록, 구독, 신고, 문의', at: answers ? 'live' : null, late: answers ? 0 : null, effect: '내용' },
    { key: 'reviews', name: '스토어 리뷰', screens: '의견', at: read[0] ?? null, late: read.length === sources.length ? 0 : null, effect: '스토어 글' },
  ]
}

export const isLate = (feed: Feed): boolean => feed.late !== 0
const timeWord = (value: string, now: number) => whenWord(value, now).replace('오늘 ', '')

/** 늦은 자료들을 한 묶음으로 말한다. 수집기가 멈추면 여러 자료가 함께 늦는다. 가장 오래된 것의 때를 적는다. */
export function lateStory(late: Feed[], now = Date.now()) {
  const worst = late.toSorted((a, b) => (b.late ?? Infinity) - (a.late ?? Infinity))[0]
  const screenOf = (feed: Feed) => feed.screens.split(' › ')[0]
  const screens = new Set(late.map(screenOf))
  const name = late.length === 1 ? worst.name : screens.size === 1 ? [...screens][0] : null
  // 같은 화면에서 같은 때에 멈춘 것은 한 문장으로 적는다.
  const parts = [...Map.groupBy(late, (feed) => `${screenOf(feed)}|${feed.at && feed.late ? timeWord(feed.at, now) : ''}`)].map(([key, feeds]) => {
    const [screen, time] = key.split('|')
    const what = `${screen === '—' ? '' : `${screen} 화면의 `}${feeds.slice(0, -1).map((feed) => `${josa(feed.effect, '과', '와')} `).join('')}${feeds.at(-1)!.effect}`
    return time ? `${josa(what, '은', '는')} ${time} 것이에요.` : `${josa(what, '이', '가')} 비어 있거나 모자라요.`
  })
  return {
    title: !name ? `자료 ${late.length}가지가 제때 안 들어와요` : worst.late ? `${name} 자료가 ${spanWord(worst.late)}째 안 들어와요` : `${name} 자료가 안 들어와요`,
    detail: parts.length > 3 ? '여러 화면이 비어 있거나 옛 숫자예요.' : parts.join(' '),
    since: worst.at && worst.late ? timeWord(worst.at, now) : null,
  }
}

/** 서버가 부르는 작업 이름(ai_jobs.kind). */
const AI_JOBS: Record<string, string> = { analyze: '영상 분석', memory_update: '코치 기억 정리', coach_start: '코칭 시작', coach_reply: '코치 답', report: '연습 노트' }

export type Warning = { key: string; title: string; detail: string }
/** 자료가 늦은 것 말고 팀이 손대야 하는 것: 곧 끝나는 열쇠, 하루 안에 실패한 AI 작업. */
export function readWarnings(snapshot: Snapshot): Warning[] {
  const tokens = list(dataOf(snapshot, 'tokens')?.items).filter((token) => (num(token.days_remaining) ?? Infinity) <= 14)
  const failed = list(dataOf(snapshot, 'core')?.operations).filter((row) => row.status === 'failed' && row.h24 > 0)
  return [
    ...tokens.map((token) => ({ key: `token-${token.name}`, title: `${josa(String(token.name), '이', '가')} ${token.days_remaining}일 뒤 끝나요`, detail: '끝나면 그 자료가 더 들어오지 않아요. 새로 받아 넣어 주세요' })),
    ...failed.map((row) => ({ key: `failed-${row.kind}`, title: `${AI_JOBS[row.kind] ?? `AI(${row.kind})`} 작업이 하루 사이 ${row.h24}번 실패했어요`, detail: '까닭은 Sentry에서 볼 수 있어요' })),
  ]
}
