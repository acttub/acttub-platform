/**
 * 마케팅 · 오가닉(무료) 채널 — 스레드·X·인스타 운영 현황.
 *
 * 원칙
 * - 광고(ads·naver_ads)와 숫자를 섞지 않는다. 이 파일은 광고 구역을 '광고에도 쓰인 게시물' 표시에만 읽는다.
 * - 조회·좋아요·답글은 플랫폼마다 정의가 다르다. 채널끼리 합산하지 않는다.
 * - 없는 값은 null → 화면에서 '미확인'. 0과 구분한다.
 */
import type { Section, Snapshot } from './ops-data'

export type Health = { level: 'ok' | 'warn' | 'error' | 'stopped' | 'unknown'; reason: string }
export type Operator = { who: string; what: string; how: string; lastRunAt: string | null; health: Health }
export type Account = { platform: 'threads' | 'x' | 'instagram'; label: string; handle: string; url: string; operators: Operator[] }
export type SourceKind = 'live' | 'none'

const KST_OFFSET_MS = 9 * 3600 * 1000
const DAY_MS = 86_400_000

const num = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null)
const str = (value: unknown): string | null => (typeof value === 'string' && value ? value : null)
const arr = (value: unknown): any[] => (Array.isArray(value) ? value : [])
const obj = (value: unknown): Record<string, any> => (value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, any>) : {})

function health(value: unknown): Health {
  const row = obj(value)
  const level = ['ok', 'warn', 'error', 'stopped', 'unknown'].includes(row.level) ? row.level : 'unknown'
  return { level, reason: str(row.reason) ?? '미확인' }
}

export function healthLabel(level: Health['level']): string {
  return { ok: '정상', warn: '경고', error: '실패', stopped: '멈춤', unknown: '미확인' }[level]
}

export function healthDot(level: Health['level']): 'good' | 'warn' | 'bad' | '' {
  return level === 'ok' ? 'good' : level === 'warn' ? 'warn' : level === 'error' || level === 'stopped' ? 'bad' : ''
}

/** '2026-10-17T09:35:14+09:00' 또는 UTC 문자열 → '10/17 09:35' (KST) */
export function kstShort(value: unknown): string {
  const text = str(value)
  if (!text) return '미확인'
  const time = Date.parse(text.replace(/([+-]\d{2})(\d{2})$/, '$1:$2'))
  if (!Number.isFinite(time)) return text
  const d = new Date(time + KST_OFFSET_MS)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getUTCMonth() + 1}/${d.getUTCDate()} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`
}

function parseTime(value: unknown): number | null {
  const text = str(value)
  if (!text) return null
  const time = Date.parse(text.replace(/([+-]\d{2})(\d{2})$/, '$1:$2'))
  return Number.isFinite(time) ? time : null
}

function pick(snapshot: Snapshot, name: string): { section: Section | null; source: SourceKind } {
  const live = snapshot.sections?.[name]
  if (live && (live.ok || live.error)) return { section: live, source: 'live' }
  return { section: null, source: 'none' }
}

const SKIP_REASON: Record<string, string> = {
  app_not_opened: '이번 회차는 앱을 안 열기로 함(사람처럼 불규칙)',
  probability_skip: '확률 추첨으로 글 안 씀',
  daily_target_reached: '오늘 목표 글 수 채움',
  six_hour_gap: '직전 글과 6시간 안 지남',
  explicit_reply_only: '답장만 하도록 지시된 회차',
  explicit_replies_only: '답장만 하도록 지시된 회차',
  rest_day: '쉬는 날',
}

export function skipReasonLabel(code: string): string {
  return SKIP_REASON[code] ?? code
}

// 앱 자체를 언급하거나 만들어 달라는 말만 센다('써보게' 같은 일반 조언은 제외).
const APP_INTEREST = /앱|어플|만들어\s*주|개발해\s*주/

function igShortcode(permalink: unknown): string | null {
  const m = str(permalink)?.match(/instagram\.com\/(?:p|reel|reels|tv)\/([A-Za-z0-9_-]+)/)
  return m ? m[1] : null
}

/** 광고 구역의 소재 퍼머링크 → 광고에도 쓰인 인스타 게시물 shortcode 집합. */
export function adShortcodes(snapshot: Snapshot): Set<string> {
  const codes = new Set<string>()
  for (const row of arr(obj(snapshot.sections?.ads?.data).ads)) {
    const code = igShortcode(obj(row).permalink)
    if (code) codes.add(code)
  }
  return codes
}

export function instagramCadence(posts: { postedAt: number | null }[], now: number) {
  const times = posts.map(p => p.postedAt).filter((t): t is number => t !== null).sort((a, b) => b - a)
  const last30 = times.filter(t => now - t <= 30 * DAY_MS).length
  const last7 = times.filter(t => now - t <= 7 * DAY_MS).length
  const recent = times.slice(0, 8)
  const gaps = recent.slice(0, -1).map((t, i) => (t - recent[i + 1]) / DAY_MS).sort((a, b) => a - b)
  const median = gaps.length ? gaps[Math.floor(gaps.length / 2)] : null
  // 최근 6주(월요일 시작, KST) 주별 게시 수
  const weekStart = (t: number) => {
    const d = new Date(t + KST_OFFSET_MS)
    const dow = (d.getUTCDay() + 6) % 7
    return Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() - dow)
  }
  const thisWeek = weekStart(now)
  const weeks = Array.from({ length: 6 }, (_, i) => {
    const start = thisWeek - (5 - i) * 7 * DAY_MS
    const d = new Date(start)
    return { label: `${d.getUTCMonth() + 1}/${d.getUTCDate()}주`, count: times.filter(t => weekStart(t) === start).length }
  })
  return {
    last7,
    last30,
    lastPostedAt: times[0] ?? null,
    daysSinceLast: times[0] !== undefined ? Math.floor((now - times[0]) / DAY_MS) : null,
    medianGapDays: median === null ? null : Math.round(median * 10) / 10,
    weeks,
  }
}

export function deriveSocial(snapshot: Snapshot, now = Date.now()) {
  const social = pick(snapshot, 'social')
  const insta = pick(snapshot, 'instagram_organic')
  const s = obj(social.section?.data)
  const ig = obj(insta.section?.data)
  const jobs = obj(s.jobs)
  const h = obj(s.health)
  const threads = obj(s.threads)
  const x = obj(s.x)
  const aside = s.threads_outreach_aside ? obj(s.threads_outreach_aside) : null

  // ── 스레드
  const threadPosts = arr(threads.posts).map((row: any) => ({
    postedAt: str(row.posted_at),
    head: str(row.head),
    permalink: str(row.permalink),
    via: row.via === 'aside_browser' ? 'Aside(브라우저)' : '헤르메스(API)',
    appMention: row.app_mention === true,
    views: num(obj(row.metrics).views),
    likes: num(obj(row.metrics).likes),
    replies: num(obj(row.metrics).replies),
    reposts: num(obj(row.metrics).reposts),
    quotes: num(obj(row.metrics).quotes),
    hasMetrics: !!row.metrics,
  }))
  const act = obj(threads.activity_7d)
  const sinceMs = now - 7 * DAY_MS
  const asideComments = arr(aside?.comments).map((row: any) => ({
    at: str(row.at),
    username: str(row.username),
    url: str(row.url),
    text: str(row.text),
    deleted: row.deleted === true,
  }))
  const kstLocal = (text: string | null) => (text ? Date.parse(`${text.replace(' ', 'T')}:00+09:00`) : NaN)
  const visits = arr(aside?.visits).map((row: any) => ({
    date: str(row.date),
    kind: row.kind === 'auto' ? '자동' : '수동',
    likes: num(row.likes),
    follows: num(row.follows),
    comments: num(row.comments),
    title: str(row.title),
  }))
  const visits7 = visits.filter(v => v.date && Date.parse(`${v.date}T23:59:59+09:00`) >= sinceMs)
  const sumKnown = (rows: typeof visits7, key: 'likes' | 'follows') => {
    const values = rows.map(r => r[key]).filter((v): v is number => v !== null)
    return values.length ? values.reduce((a, b) => a + b, 0) : null
  }
  const lastVisit = visits.map(v => v.date).filter(Boolean).sort().at(-1) ?? null
  const asideHealth: Health = !aside
    ? { level: 'unknown', reason: '이 맥의 기록이 아직 서버로 안 올라옴(루틴 수정 승인 대기)' }
    : lastVisit && now - Date.parse(`${lastVisit}T23:59:59+09:00`) <= 3 * DAY_MS
      ? { level: 'ok', reason: `최근 방문 ${lastVisit} · 맥이 꺼져 있으면 그 회차는 건너뜀` }
      : { level: 'warn', reason: `최근 방문 기록 ${lastVisit ?? '없음'} · 3일 넘게 없음` }

  // ── X
  const xPosts = arr(x.posts).map((row: any) => ({
    postedAt: str(row.posted_at),
    head: str(row.head),
    permalink: str(row.permalink),
    views: num(obj(row.metrics).impression_count ?? obj(row.metrics).views),
    likes: num(obj(row.metrics).like_count ?? obj(row.metrics).likes),
    replies: num(obj(row.metrics).reply_count ?? obj(row.metrics).replies),
    reposts: num(obj(row.metrics).retweet_count ?? obj(row.metrics).reposts),
    hasMetrics: !!row.metrics,
  }))
  const budget = x.budget ? obj(x.budget) : null

  // ── 인스타
  const adCodes = adShortcodes(snapshot)
  const igPosts = arr(ig.posts).map((row: any) => {
    const ins = obj(row.insights)
    const views = num(ins.views)
    const reach = num(ins.reach)
    return {
      postedAt: parseTime(row.posted_at),
      postedAtText: str(row.posted_at),
      kind: row.product === 'REELS' ? '릴스' : row.type === 'CAROUSEL_ALBUM' ? '캐러셀' : row.type === 'VIDEO' ? '영상' : row.type === 'IMAGE' ? '사진' : (str(row.type) ?? '미확인'),
      head: str(row.head),
      permalink: str(row.permalink),
      views,
      // 2026-10-18 확인: 조회가 있는데 도달이 0으로 오는 게시물이 많다(API 값 신뢰 불가) → 미확인 처리.
      reach: reach === 0 && (views ?? 0) > 0 ? null : reach,
      likes: num(row.likes),
      comments: num(row.comments),
      saved: num(ins.saved),
      shares: num(ins.shares),
      insightError: str(row.insight_error),
      usedInAds: adCodes.has(igShortcode(row.permalink) ?? ''),
    }
  })
  const igJob = obj(jobs.instagram)

  const accounts: Account[] = [
    {
      platform: 'threads',
      label: '스레드',
      handle: '@acttub_com',
      url: 'https://www.threads.com/@acttub_com',
      operators: [
        { who: '헤르메스 (인성 서버)', what: '우리 글 게시 · 우리 글 댓글 답장 · 반응 기록', how: 'Threads 공식 API · 크론 09~23시 2시간마다 + 랜덤 지연', lastRunAt: str(threads.last_run_at) ?? str(obj(jobs.threads).last_run_at), health: health(h.threads_hermes) },
        { who: '헤르메스 (토큰 감시)', what: 'Threads 토큰 50일 갱신', how: '매시 확인', lastRunAt: str(obj(jobs.threads_token).last_run_at), health: health(h.threads_token) },
        { who: 'Aside 루틴 (우영 맥)', what: '남의 글 좋아요 · 댓글 · 팔로우', how: '브라우저 · 하루 12번 깨서 실제 방문 1~2회', lastRunAt: lastVisit, health: asideHealth },
      ],
    },
    {
      platform: 'x',
      label: 'X',
      handle: '@acttub0427',
      url: 'https://x.com/acttub0427',
      operators: [
        {
          who: '헤르메스 (인성 서버)',
          what: '게시 · 좋아요 · 답글 · 팔로우 · DM 답장 (10/18 결정, 구현 중)',
          how: `X 공식 API · ${x.live_enabled ? '켜짐' : '꺼짐'}${x.control_mode ? ` (${x.control_mode})` : ''}${x.state_exists ? '' : ' · 상태 파일 없음'}`,
          lastRunAt: str(obj(jobs.x).last_run_at),
          health: health(h.x_hermes),
        },
      ],
    },
    {
      platform: 'instagram',
      label: '인스타그램',
      handle: '@acttub_com',
      url: 'https://www.instagram.com/acttub_com/',
      operators: [
        {
          who: '사람 + Aside (캐러셀·릴스 제작)',
          what: '게시물 제작 · 게시 (게시마다 사용자 승인)',
          how: '수동 게시 · 지표는 ops 수집기가 Meta Graph API(기존 토큰)로 읽음',
          lastRunAt: igPosts[0]?.postedAtText ?? null,
          health: insta.section?.ok ? { level: 'ok', reason: '게시물 지표 읽기 정상' } : { level: insta.section ? 'error' : 'unknown', reason: insta.section?.error ?? '수집기 구역 없음' },
        },
        ...(jobs.instagram
          ? [{
              who: '헤르메스 cards 자동 발행 크론',
              what: '카드 피드·스토리 자동 발행 (대상 계정은 이 화면에서 미확인)',
              how: `${str(igJob.schedule) ?? ''} · ${igJob.enabled ? '켜짐' : '꺼짐'}`,
              lastRunAt: str(igJob.last_run_at),
              health: health(h.instagram_hermes),
            }]
          : []),
      ],
    },
  ]

  return {
    sources: { social: social.source, instagram: insta.source },
    socialError: social.section && !social.section.ok ? social.section.error : null,
    instagramError: insta.section && !insta.section.ok ? insta.section.error : null,
    accounts,
    threads: {
      metricsAt: str(threads.metrics_at),
      posts: threadPosts,
      activity: {
        runs: num(act.runs),
        appOpenedRuns: num(act.app_opened_runs),
        posts: num(act.posts),
        replies: num(act.replies),
        commentsReceived: num(act.comments_received),
        skipReasons: Object.entries(obj(act.skip_reasons)).map(([code, n]) => ({ code, label: skipReasonLabel(code), n: num(n) ?? 0 })),
      },
      repliesRecent: arr(threads.replies_recent).map((r: any) => ({ at: str(r.at), head: str(r.head), permalink: str(r.permalink) })),
      returning: arr(threads.returning).map((r: any) => ({ username: str(r.username), days: num(r.days), comments: num(r.comments), lastAt: str(r.last_at) })),
      voices: arr(threads.voices).map((v: any) => ({ at: str(v.at), username: str(v.username), text: str(v.text), appInterest: APP_INTEREST.test(String(v.text ?? '')) })),
      voicesPromoSkipped: num(threads.voices_promo_skipped),
      lastReport: str(threads.last_report),
      outreach: aside
        ? {
            exportedAt: str(aside.exported_at),
            basis: str(aside.basis),
            comments7: asideComments.filter(c => (kstLocal(c.at) || 0) >= sinceMs),
            commentsAll: asideComments,
            visits7: visits7.length,
            likes7: sumKnown(visits7, 'likes'),
            follows7: sumKnown(visits7, 'follows'),
            schedule: arr(aside.schedule).map((r: any) => ({ date: str(r.date), target: str(r.target), note: str(r.note) })),
          }
        : null,
    },
    x: {
      liveEnabled: x.live_enabled === true,
      mode: str(x.control_mode),
      stateExists: x.state_exists === true,
      halted: str(x.halted),
      posts: xPosts,
      budget: budget
        ? {
            rolling31: num(budget.rolling31_usd),
            today: num(budget.today_usd),
            limit: num(budget.limit_usd),
            softStop: num(budget.soft_stop_usd),
            reserve: num(budget.safety_reserve_usd),
            blocked: budget.proactive_blocked === true,
          }
        : null,
    },
    instagram: {
      account: ig.account ? { username: str(obj(ig.account).username), followers: num(obj(ig.account).followers), mediaCount: num(obj(ig.account).media_count) } : null,
      posts: igPosts,
      cadence: instagramCadence(igPosts, now),
    },
  }
}

export type SocialView = ReturnType<typeof deriveSocial>
