/** 화면이 쓰는 자료가 제때 들어오는지. 「오늘」의 챙길 일과 시스템 화면이 같은 목록을 본다. */
import type { Snapshot } from './ops-data'
import { at, list } from './rows'
import { coreClock, dataOf, num } from './snapshot'
import { josa, spanWord } from './words'

const HOUR = 60 * 60_000
/** 수집기는 15분마다 돈다. 세 번 거르면 멈춘 것으로 본다. */
const COLLECT_LATE = 0.75 * HOUR
/** 백업은 하루 한 번 뜬다. */
const BACKUP_LATE = 30 * HOUR

export type Feed = {
  key: string
  name: string
  /** 이 자료를 쓰는 화면. */
  screens: string
  at: string | null
  /** 늦은 만큼(ms). 제때면 0, 언제부터인지 모르면 null 이다. */
  late: number | null
  /** 늦었을 때 화면이 어떤 숫자를 보이는지. */
  effect: string
}
type Source = { key: string; name: string; screens: string; sections: string[]; effect: string }
const SOURCES: Source[] = [
  { key: 'traffic', name: '온 곳과 앱을 연 사람', screens: '유입', sections: ['app', 'edge', 'traffic', 'funnel', 'seo'], effect: '유입 화면의 온 곳 숫자' },
  { key: 'ads', name: '메타와 네이버 광고', screens: '유입 › 광고', sections: ['ads', 'naver_ads'], effect: '유입 화면의 광고 숫자' },
  { key: 'social', name: '우리 글', screens: '유입 › 우리 글', sections: ['social', 'instagram_organic'], effect: '유입 화면의 우리 글 숫자' },
  { key: 'reviews', name: '스토어와 앱 안 의견', screens: '의견', sections: ['review', 'play'], effect: '의견 화면의 스토어 숫자' },
  { key: 'ai', name: 'AI 비용', screens: '시스템 › AI 비용', sections: ['ai_usage', 'ai_keys'], effect: 'AI 비용 숫자' },
]

/** 구역이 스스로 적은 기준 시각. 없으면 모은 시각을 쓴다. */
const timeOf = (snapshot: Snapshot, name: string): string => {
  const data = snapshot.sections[name]?.data
  return [data?.fetched_at, data?.as_of, data?.today_fetched_at].find((value) => typeof value === 'string') ?? snapshot.generated_at
}

function collected(snapshot: Snapshot, source: Source, now: number): Feed {
  // 수집기가 아직 내지 않는 구역은 화면에서도 비어 있다. 한 구역이라도 실패하면 늦은 것이다.
  const own = source.sections.filter((name) => snapshot.sections[name])
  const failed = own.some((name) => !snapshot.sections[name].ok || snapshot.sections[name].data?.stale === true)
  const times = own.filter((name) => snapshot.sections[name].ok).map((name) => timeOf(snapshot, name)).sort()
  const stopped = now - at(snapshot.generated_at) > COLLECT_LATE
  const oldest = times[0] ?? null
  return { ...source, at: oldest, late: failed || stopped ? (oldest ? now - at(oldest) : null) : 0 }
}

export function readFeeds(snapshot: Snapshot, backupAt: string | null, now = Date.now()): Feed[] {
  const core = dataOf(snapshot, 'core')
  const clock = coreClock(snapshot)
  const counted = core && !core.live_error && core.source !== 'backup'
  return [
    { key: 'core', name: '가입, 연습', screens: '오늘, 배우, 이용', at: core ? new Date(clock.asOfMs).toISOString() : null, late: counted ? 0 : core ? now - clock.asOfMs : null, effect: '오늘, 배우, 이용 화면의 숫자' },
    ...SOURCES.map((source) => collected(snapshot, source, now)),
    { key: 'backup', name: 'DB 백업', screens: '—', at: backupAt, late: backupAt && now - at(backupAt) <= BACKUP_LATE ? 0 : backupAt ? now - at(backupAt) : null, effect: '백업' },
  ]
}

export const isLate = (feed: Feed): boolean => feed.late !== 0
/** 「온 곳과 앱을 연 사람 자료가 두 시간째 안 들어와요」 */
export const lateTitle = ({ name, late }: Feed): string =>
  late ? `${name} 자료가 ${spanWord(late)}째 안 들어와요` : `${name} 자료가 안 들어와요`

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
