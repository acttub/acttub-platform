/**
 * 마케팅 · 오가닉(무료) 채널 — 스레드·X·인스타 운영 현황. 화면은 수집본 줄을 그대로 읽고, 여기서는 세거나 고쳐 읽을 것만 만든다.
 *
 * 원칙
 * - 광고(ads·naver_ads)와 숫자를 섞지 않는다. 광고 구역은 '광고에도 쓰인 게시물' 표시에만 읽는다.
 * - 조회·좋아요·답글은 플랫폼마다 정의가 다르다. 채널끼리 합산하지 않는다.
 * - 없는 값은 null → 화면에서 '미확인'. 0과 구분한다.
 */
import { mondayOf } from './cohorts'
import { DAY, addDays, kstDate, kstHm, md } from './days'
import { at, list, sumKnown, text, type Row } from './rows'
import { num, type SnapshotLike } from './snapshot'

/** 상태마다 점 색과 이름. */
export const HEALTH: Record<string, [dot: string, label: string]> = {
  ok: ['good', '정상'], warn: ['warn', '경고'], error: ['bad', '실패'], stopped: ['bad', '멈춤'], unknown: ['', '미확인'],
}

/** 헤르메스가 글을 안 쓴 까닭. */
export const SKIP_REASONS: Record<string, string> = {
  app_not_opened: '이번 회차는 앱을 안 열기로 함(사람처럼 불규칙)',
  probability_skip: '확률 추첨으로 글 안 씀',
  daily_target_reached: '오늘 목표 글 수 채움',
  six_hour_gap: '직전 글과 6시간 안 지남',
  explicit_reply_only: '답장만 하도록 지시된 회차',
  explicit_replies_only: '답장만 하도록 지시된 회차',
  rest_day: '쉬는 날',
}

/** 앱 자체를 언급하거나 만들어 달라는 말만 센다('써보게' 같은 일반 조언은 제외). */
export const APP_INTEREST = /앱|어플|만들어\s*주|개발해\s*주/

/** '10/17 09:35'(KST). 못 읽는 시각은 받은 글 그대로 보인다. */
export const kstShort = (value: unknown): string => (Number.isNaN(at(value)) ? text(value) ?? '미확인' : kstHm(text(value)))

const igShortcode = (permalink: unknown) => /instagram\.com\/(?:p|reels?|tv)\/([\w-]+)/.exec(text(permalink) ?? '')?.[1]
/** 광고 소재로도 쓰인 인스타 게시물. */
export const adShortcodes = (snapshot: SnapshotLike) => new Set(list(snapshot.sections.ads?.data?.ads).flatMap((ad) => igShortcode(ad.permalink) ?? []))

export function instagramCadence(posts: { postedAt: number | null }[], now: number) {
  const times = posts.flatMap((post) => post.postedAt || []).sort((a, b) => b - a)
  const gaps = times.slice(1, 8).map((time, i) => (times[i] - time) / DAY).sort((a, b) => a - b)
  const within = (days: number) => times.filter((time) => now - time <= days * DAY).length
  const weekOf = (time: number) => mondayOf(kstDate(time)!)
  return {
    last7: within(7), last30: within(30), lastPostedAt: times.length ? new Date(times[0]).toISOString() : null,
    daysSinceLast: times.length ? Math.floor((now - times[0]) / DAY) : null,
    medianGapDays: gaps.length ? Math.round(gaps[Math.floor(gaps.length / 2)] * 10) / 10 : null,
    /** 최근 6주(월요일 시작)에 주마다 올린 수. */
    weeks: [-5, -4, -3, -2, -1, 0].map((weeks) => addDays(weekOf(now), weeks * 7))
      .map((monday) => ({ label: `${md(monday)}주`, count: times.filter((time) => weekOf(time) === monday).length })),
  }
}

/** 스레드와 X 의 우리 글. 같은 숫자를 X 는 다른 이름으로 준다. */
const postsOf = (rows: unknown): Row[] => list(rows).map((row) => {
  const metric = (name: string, xName: string) => num(row.metrics?.[xName] ?? row.metrics?.[name])
  return { ...row, views: metric('views', 'impression_count'), likes: metric('likes', 'like_count'), replies: metric('replies', 'reply_count'), reposts: metric('reposts', 'retweet_count') }
})

const KINDS: Record<string, string> = { CAROUSEL_ALBUM: '캐러셀', VIDEO: '영상', IMAGE: '사진' }
function instagramPosts(rows: unknown, snapshot: SnapshotLike): (Row & { postedAt: number })[] {
  const inAds = adShortcodes(snapshot)
  return list(rows).map((row) => {
    const { views, reach, saved, shares } = row.insights ?? {}
    return {
      ...row, views, saved, shares, postedAt: at(row.posted_at), usedInAds: inAds.has(igShortcode(row.permalink) ?? ''),
      kind: row.product === 'REELS' ? '릴스' : KINDS[row.type] ?? text(row.type) ?? '미확인',
      // 2026-10-18 확인: 조회가 있는데 도달이 0으로 오는 게시물이 많다(API 값 신뢰 불가) → 미확인 처리.
      reach: reach === 0 && views > 0 ? null : reach,
    }
  })
}

const onOff = (value: unknown) => (value ? '켜짐' : '꺼짐')

export function deriveSocial(snapshot: SnapshotLike, now = Date.now()) {
  const read = (name: string) => {
    const section = snapshot.sections[name], live = !!(section?.ok || section?.error)
    return { source: live ? 'live' : 'none', error: section?.ok ? null : section?.error || null, data: ((live && section?.data) || {}) as Row }
  }
  const social = read('social'), instagram = read('instagram_organic'), igPosts = instagramPosts(instagram.data.posts, snapshot)
  const [threads, x, jobs, health]: Row[] = ['threads', 'x', 'jobs', 'health'].map((name) => social.data[name] ?? {})

  // Aside 가 남의 글을 다녀간 기록. 맥에서 올리므로 없을 수 있다.
  const aside: Row | null = social.data.threads_outreach_aside || null, weekAgo = now - 7 * DAY
  const visits = list(aside?.visits).filter((visit) => text(visit.date)), endOf = (day: string) => at(`${day}T23:59:59+09:00`)
  const visits7 = visits.filter((visit) => endOf(visit.date) >= weekAgo), lastVisit: string | null = visits.map((visit) => visit.date).sort().at(-1) ?? null
  const asideHealth = !aside
    ? { level: 'unknown', reason: '이 맥의 기록이 아직 서버로 안 올라옴(루틴 수정 승인 대기)' }
    : lastVisit && now - endOf(lastVisit) <= 3 * DAY
      ? { level: 'ok', reason: `최근 방문 ${lastVisit} · 맥이 꺼져 있으면 그 회차는 건너뜀` }
      : { level: 'warn', reason: `최근 방문 기록 ${lastVisit ?? '없음'} · 3일 넘게 없음` }

  const accounts = [
    { platform: 'threads', label: '스레드', handle: '@acttub_com', url: 'https://www.threads.com/@acttub_com', operators: [
      { who: '헤르메스 (인성 서버)', what: '우리 글 게시 · 우리 글 댓글 답장 · 반응 기록', how: 'Threads 공식 API · 크론 09~23시 2시간마다 + 랜덤 지연', ranAt: threads.last_run_at || jobs.threads?.last_run_at, health: health.threads_hermes },
      { who: '헤르메스 (토큰 감시)', what: 'Threads 토큰 50일 갱신', how: '매시 확인', ranAt: jobs.threads_token?.last_run_at, health: health.threads_token },
      { who: 'Aside 루틴 (우영 맥)', what: '남의 글 좋아요 · 댓글 · 팔로우', how: '브라우저 · 하루 12번 깨서 실제 방문 1~2회', ranAt: lastVisit && `${lastVisit}T00:00+09:00`, health: asideHealth },
    ] },
    { platform: 'x', label: 'X', handle: '@acttub0427', url: 'https://x.com/acttub0427', operators: [
      {
        who: '헤르메스 (인성 서버)', what: '게시 · 좋아요 · 답글 · 팔로우 · DM 답장 (10/18 결정, 구현 중)', ranAt: jobs.x?.last_run_at, health: health.x_hermes,
        how: `X 공식 API · ${onOff(x.live_enabled)}${x.control_mode ? ` (${x.control_mode})` : ''}${x.state_exists ? '' : ' · 상태 파일 없음'}`,
      },
    ] },
    { platform: 'instagram', label: '인스타그램', handle: '@acttub_com', url: 'https://www.instagram.com/acttub_com/', operators: [
      {
        who: '사람 + Aside (캐러셀·릴스 제작)', what: '게시물 제작 · 게시 (게시마다 사용자 승인)', how: '수동 게시 · 지표는 ops 수집기가 Meta Graph API(기존 토큰)로 읽음', ranAt: igPosts[0]?.posted_at,
        health: instagram.source === 'none' ? { level: 'unknown', reason: '수집기 구역 없음' } : instagram.error ? { level: 'error', reason: instagram.error } : { level: 'ok', reason: '게시물 지표 읽기 정상' },
      },
      ...(jobs.instagram ? [{
        who: '헤르메스 cards 자동 발행 크론', what: '카드 피드·스토리 자동 발행 (대상 계정은 이 화면에서 미확인)', ranAt: jobs.instagram.last_run_at, health: health.instagram_hermes,
        how: `${jobs.instagram.schedule ?? ''} · ${onOff(jobs.instagram.enabled)}`,
      }] : []),
    ] },
  ]

  return {
    accounts, sources: { social: social.source, instagram: instagram.source }, socialError: social.error, instagramError: instagram.error,
    threads: { ...threads, posts: postsOf(threads.posts) } as Row,
    outreach: aside && {
      ...aside, visits7: visits7.length, likes7: sumKnown(visits7.map((visit) => visit.likes)), follows7: sumKnown(visits7.map((visit) => visit.follows)),
      // 댓글 시각은 '2026-10-17 09:35' 처럼 한국 시각으로 적혀 온다.
      comments7: list(aside.comments).filter((comment) => at(`${text(comment.at)?.replace(' ', 'T')}:00+09:00`) >= weekAgo).length,
    } as Row,
    x: { ...x, liveEnabled: x.live_enabled === true, posts: postsOf(x.posts), budget: x.budget || null } as Row,
    instagram: { account: instagram.data.account as Row | undefined, posts: igPosts, cadence: instagramCadence(igPosts, now) },
  }
}
