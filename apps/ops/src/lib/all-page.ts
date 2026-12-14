import { analysisRate, deriveApp } from './app-analytics'
import { deriveSeo } from './seo-search'
import { derivePlay } from './play-store'
import * as opsData from './ops-data'
import type { Snapshot } from './ops-data'

export type AllPageOptions = {
  snapshotStale?: string | null
  probes?: Awaited<ReturnType<typeof opsData.runLiveProbes>>
}

/** 모든 상세 구역이 같은 스냅샷에서 공유하는 화면 모델을 한 번만 계산한다. */
export function deriveAllPage(snapshot: Snapshot, options: AllPageOptions = {}) {
  const snapshotStale = options.snapshotStale ?? null
  const probes = options.probes ?? {
    domains: [],
    health: { status: null, ms: null, error: null, model: null },
    consents: { status: null, error: null, documents: [] },
  }
  const derived = opsData.derive(snapshot)
  const {
    count,
    won,
    usd,
    perUnit,
    adName,
    ratio,
    adStatus,
    adDestination,
    monthDay,
    dateTime,
    hourish,
    costCell,
    tokenSource,
    vercelProject,
    shortDay,
    SOURCE,
    SERIES_COLORS,
    BASES,
    CHANNEL_NAMES,
    USD_KRW,
    coreSourceLabel,
    kstTime,
    TEAM_ROUTINE,
  } = opsData
  const {
    sections,
    core,
    sprintGoal,
    ads,
    review,
    funnel,
    coreFunnels,
    inflowRoutes,
    inflowTotals,
    edgeYesterday,
    usedPeople,
    signedUpPeople,
    signupsYesterday,
    activeYesterday,
    teamExcluded,
    reviewCounts,
    productHint,
    reachHint,
    aiHint,
    jiraHint,
    funnelTop,
    stepUsers,
    hasTeamFilter,
    edge,
    traffic,
    coreSignup,
    coreSession,
    todayClicks,
    todayEvents,
    lastHour,
    nowBasis,
    adsToday,
    nowCollectedAt,
    coreGa4,
    metaRows,
    metaTotal,
    trafficTotal7d,
    dailyActive,
    subprojectFunnelRows,
    subprojectVisitsError,
    trendSeries,
    chartDays,
    TREND,
    plotW,
    plotH,
    stepX,
    trendTicks,
    trendDayTicks,
    weekBars,
    weekMax,
    channelBars,
    channelMax,
    adReachRows,
    adReachHasContent,
    labelCampaign,
    labelContent,
    paidByHost,
    dailySessions,
    newReturning,
    trendX,
    trendY,
    trendPath,
    adsAverages,
    aiUsage,
    aiRows,
    aiUnpriced,
    aiCost24,
    aiCost7d,
    servers,
    deploys,
    tokens,
    awsCost,
    serverHosts,
    serverBad,
    jira,
    activeSprints,
    nextOccurrence,
    daysLeft,
  } = derived
  const sprintGoalRows = sprintGoal
    ? [
        { label: 'DAU', basis: '기준일 하루', value: sprintGoal.dau, target: sprintGoal.targets.dau },
        { label: 'WAU', basis: '기준일까지 7일', value: sprintGoal.wau, target: sprintGoal.targets.wau },
        {
          label: '코칭 세션',
          basis: '스프린트 누적',
          value: sprintGoal.coach_sessions,
          target: sprintGoal.targets.coach_sessions,
        },
      ].map((row) => ({
        ...row,
        percentage: row.value === null || row.target <= 0 ? null : (row.value / row.target) * 100,
      }))
    : []
  // '쓴 사람' 옆 세션 건수 — 팀 계정 제외 여부는 코어 지표 전체와 같은 기준을 따른다.
  const usedSessions = hasTeamFilter ? coreSession?.total_real ?? null : coreSession?.total ?? null
  const awsCostDaily = Array.isArray(awsCost.daily) ? awsCost.daily.slice(-14) : []
  const coreFunnelsByPlatform =
    sections.core?.ok && core.funnels_by_platform && typeof core.funnels_by_platform === 'object'
      ? core.funnels_by_platform as Record<string, Record<string, any[]>>
      : null
  /* 운영 API 로 채우는 동안은 퍼널이 '전체' 하나만 온다. 빈 기준까지 탭으로 그리면
     기본 선택(첫 탭)이 빈 퍼널이라 카드가 통째로 비어 보인다 — 값이 있는 기준만 둔다.
     플랫폼 퍼널이 온 뒤에는 수집 계약이 세 기준을 모두 보장하므로 3×3 틀을 고정한다. */
  const funnelBases = coreFunnelsByPlatform
    ? BASES
    : BASES.filter((b) => (coreFunnels[b.key] ?? []).length > 0)
  const DAILY_ACTIVE = { w: 720, h: 240, left: 46, right: 14, top: 14, bottom: 26 }
  const dailyActivePlotW = DAILY_ACTIVE.w - DAILY_ACTIVE.left - DAILY_ACTIVE.right
  const dailyActivePlotH = DAILY_ACTIVE.h - DAILY_ACTIVE.top - DAILY_ACTIVE.bottom
  const dailyActiveWindowSignups = dailyActive.reduce(
    (sum: number, row: any) => sum + (row.signups_real ?? 0),
    0
  )
  const dailyActiveBase = Math.max(
    0,
    (coreSignup?.total_real ?? dailyActiveWindowSignups) - dailyActiveWindowSignups
  )
  let dailyActiveRunningSignups = dailyActiveBase
  const dailyActiveCumulative = dailyActive.map((row: any) => {
    dailyActiveRunningSignups += row.signups_real ?? 0
    return dailyActiveRunningSignups
  })
  const dailyActiveInflowByDate = new Map<string, number>()
  /* 앱 다운은 스토어로 가기 전 거치는 /go 페이지를 연 기기(IP) 수 — 유입과 같은 자리(edge)에서 온다. */
  const dailyActiveDownloadsByDate = new Map<string, number>()
  if (sections.edge?.ok && Array.isArray(sections.edge?.data?.days)) {
    const putEdge = (row: any, key: string, into: Map<string, number>) => {
      const date = String(row?.date ?? '')
      if (!date || row?.[key] == null) return
      const value = Number(row[key])
      if (Number.isFinite(value)) into.set(date, value)
    }
    for (const row of [...sections.edge.data.days, sections.edge.data.today]) {
      if (!row) continue
      putEdge(row, 'devices', dailyActiveInflowByDate)
      putEdge(row, 'downloads', dailyActiveDownloadsByDate)
    }
  }
  const dailyActiveInflow = dailyActive.map((row: any) =>
    dailyActiveInflowByDate.has(row.date) ? dailyActiveInflowByDate.get(row.date)! : null
  )
  const dailyActiveDownloads = dailyActive.map((row: any) =>
    dailyActiveDownloadsByDate.has(row.date) ? dailyActiveDownloadsByDate.get(row.date)! : null
  )
  const dailyActiveMax = Math.max(
    1,
    ...dailyActiveCumulative,
    ...dailyActiveInflow.filter((value): value is number => value !== null),
    ...dailyActiveDownloads.filter((value): value is number => value !== null),
    ...dailyActive.map((row: any) => row.signups_real ?? 0),
    ...dailyActive.map((row: any) => row.active_real ?? 0),
    ...dailyActive.map((row: any) => row.returning_real ?? 0),
    ...dailyActive.map((row: any) => row.active_app_real).filter((value: any) => typeof value === 'number'),
    ...dailyActive.map((row: any) => row.signups_app_real).filter((value: any) => typeof value === 'number')
  )
  const dailyActiveSlot = dailyActivePlotW / Math.max(1, dailyActive.length)
  const dailyActiveBarWidth = Math.min(10, dailyActiveSlot * 0.68)
  const dailyActiveY = (value: number) =>
    DAILY_ACTIVE.top + dailyActivePlotH - (value / dailyActiveMax) * dailyActivePlotH
  const dailyActiveTicks = [0, 0.5, 1].map((ratio) => ({
    ratio,
    value: Math.round(dailyActiveMax * ratio),
  }))
  const dailyActiveDayTicks = dailyActive.length
    ? [...new Set([0, Math.floor((dailyActive.length - 1) / 2), dailyActive.length - 1])]
    : []
  const { domains, health, consents } = probes
  const alarms = opsData.buildAlarms(domains, consents, snapshotStale, derived)
  const infraHint = opsData.buildInfraHint(domains, alarms, derived)
  /* 기기별 '팀 포함' 가입자 수. 기기 표를 한 장으로 합치면서 이 열만 다른
     집계(devices.signup)에서 끌어온다 — 기기 이름이 열쇠다. */
  const signupWithTeam = new Map<string, number>(
    (derived.core?.devices?.signup ?? []).map((row: any) => [row.device, row.users])
  )
  const adsHint = `광고 ${won(ads.totals?.spend)} · 랜딩 도착 ${count(ads.totals?.landing_page_views)}`
  const app = deriveApp(sections.app)
  // 검색 노출(Search Console). 수집기가 구역을 보내기 전엔 미연결로 그려진다.
  const seo = deriveSeo(sections.seo)
  // Play 스토어 등록정보 방문→설치(ASO). 보고서가 며칠 늦어 마지막 보고서 날짜를 같이 보인다.
  const play = derivePlay(sections.play)
  /* 앱 일별 배열의 마지막 행은 오늘 진행 중 값이다. 마지막에서 두 번째를 무조건
     어제로 잡으면 수집 지연 때 날짜가 틀리므로, 렌더 시점의 KST 어제를 직접 찾는다. */
  const kstToday = new Date(Date.now() + 9 * 60 * 60 * 1_000)
  kstToday.setUTCDate(kstToday.getUTCDate() - 1)
  const kstYesterday = kstToday.toISOString().slice(0, 10)
  const appYesterday = app.ok
    ? app.days.find((row) => row.date === kstYesterday)?.users ?? null
    : null
  /* 코어 일별 행은 웹·앱을 한 날짜축에 맞춘 결과다. 수집기 배포 전 행에는 필드가
     없으므로 하나라도 실제 숫자가 온 계열만 차트와 토글에 올린다. */
  const hasDailyAppActive = dailyActive.some((row: any) => row.active_app_real !== null)
  const hasDailyAppSignups = dailyActive.some((row: any) => row.signups_app_real !== null)
  const hasDailyAppSeries = hasDailyAppActive || hasDailyAppSignups
  const hasDailyCoach = dailyActive.some((row: any) => row.coach_real !== null)
  const DAILY_APP_ACTIVE_COLOR = SERIES_COLORS[3]
  const DAILY_WEB_ACTIVE_COLOR = '#7048b6'
  const DAILY_COACH_COLOR = '#0a9396'
  const DAILY_APP_SIGNUP_COLOR = SERIES_COLORS[4]
  const DAILY_DOWNLOAD_COLOR = SERIES_COLORS[5]
  const funnelPlatforms = [
    { key: 'all', label: '전체', source: null },
    { key: 'app', label: '앱', source: '앱' },
    { key: 'web', label: '웹', source: '웹' },
  ] as const
  function platformFunnelRows(basisKey: string, platformKey: string): any[] {
    if (platformKey === 'all') return coreFunnels[basisKey] ?? []
    const source = platformKey === 'app' ? '앱' : '웹'
    const rows = coreFunnelsByPlatform?.[basisKey]?.[source]
    return Array.isArray(rows) ? rows : []
  }
  const reviewApp =
    sections.review?.ok && review.app && typeof review.app === 'object' ? review.app : null
  const reviewAppError =
    sections.review?.ok && !reviewApp && typeof review.app_error === 'string' && review.app_error
      ? review.app_error
      : null
  const appAnalysisDaily = Array.isArray(core?.app_analysis_daily) ? core.app_analysis_daily : null
  const appAnalysisToday = analysisRate(
    appAnalysisDaily ? appAnalysisDaily[appAnalysisDaily.length - 1] : null
  )
  const appAnalysis7d = analysisRate(
    appAnalysisDaily?.reduce(
      (total: { start: number; complete: number; failed: number }, row: any) => ({
        start: total.start + row.start,
        complete: total.complete + row.complete,
        failed: total.failed + row.failed,
      }),
      { start: 0, complete: 0, failed: 0 }
    )
  )
  const amplitude = sections.amplitude?.data ?? {}
  const amplitudeSteps: any[] = Array.isArray(amplitude.funnel?.steps) ? amplitude.funnel.steps : []
  const amplitudeDays: any[] = Array.isArray(amplitude.active?.days) ? amplitude.active.days : []
  const amplitudeFailures: any[] = Array.isArray(amplitude.failures) ? amplitude.failures : []
  /* 구버전 스냅샷에는 replays 자체가 없다. recent가 실제 배열일 때만 받아,
     없는 자료를 0건으로 보이지 않는다. */
  const amplitudeReplays: any[] = Array.isArray(amplitude.replays?.recent)
    ? amplitude.replays.recent
    : []
  const replayTimeFormat = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Seoul',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
  const replayTime = (value: unknown) => {
    const raw = String(value ?? '')
    const parsed = new Date(raw)
    if (!raw || Number.isNaN(parsed.getTime())) return raw || '—'
    const parts = Object.fromEntries(
      replayTimeFormat.formatToParts(parsed).map((part) => [part.type, part.value])
    )
    return `${parts.month}-${parts.day} ${parts.hour}:${parts.minute}`
  }
  /* 실시간 원본 288칸은 운영 화면에서 읽을 수 있는 정보보다 소음이 훨씬 많다.
     마지막 여섯 5분 버킷이 모두 있을 때만 더해, 결측을 0명으로 만들지 않는다. */
  const amplitudeRealtimeTail: any[] = Array.isArray(amplitude.realtime?.buckets)
    ? amplitude.realtime.buckets.slice(-6)
    : []
  const amplitudeRecentUsers =
    amplitudeRealtimeTail.length === 6 &&
    amplitudeRealtimeTail.every((row: any) => typeof row?.users === 'number')
      ? amplitudeRealtimeTail.reduce((sum: number, row: any) => sum + row.users, 0)
      : null
  
  /* Meta 의 ad_id 는 GA4 수동 광고 콘텐츠(content)에 그대로 들어온다. 광고별로
     한 번만 묶어 두고, 화면 숫자와 정렬 data-* 가 같은 계산을 쓰게 한다. */
  const adsWindow7d = ads.basis?.window_7d ?? {}
  const adsWindow7dError = adsWindow7d.error ? String(adsWindow7d.error) : null
  const adsWindow7dAvailable =
    !adsWindow7dError &&
    typeof adsWindow7d.date_start === 'string' &&
    typeof adsWindow7d.date_stop === 'string'
  const funnelContents: any[] = Array.isArray(funnel.contents) ? funnel.contents : []
  const adRows = (Array.isArray(ads.ads) ? ads.ads : []).map((row: any) => {
    const adId = row?.ad_id === null || row?.ad_id === undefined ? null : String(row.ad_id)
    const matches = adId === null
      ? []
      : funnelContents.filter((item: any) => String(item?.content) === adId)
    const coreMatches = matches.filter(
      (item: any) => item?.host === 'acttub.com' && typeof item?.seven_days_sessions === 'number'
    )
    const subMatches = matches.filter(
      (item: any) => item?.host !== 'acttub.com' && typeof item?.seven_days_sessions === 'number'
    )
  
    return {
      row,
      matched: matches.length > 0,
      coreSessions: matches.length > 0
        ? coreMatches.reduce((sum: number, item: any) => sum + item.seven_days_sessions, 0)
        : null,
      subSessions: matches.length > 0
        ? subMatches.reduce((sum: number, item: any) => sum + item.seven_days_sessions, 0)
        : null,
    }
  })
  const trackedAdsCount = adRows.filter((item) => item.matched).length
  const untrackedSpend7d = adsWindow7dAvailable
    ? adRows
        .filter((item) => !item.matched)
        .reduce(
          (sum, item) => sum + (typeof item.row.spend_7d === 'number' ? item.row.spend_7d : 0),
          0
        )
    : null
  const hasProfileLandingZero7d = adsWindow7dAvailable && adRows.some(({ row }) =>
    row.landing_page_views_7d === 0 && Number(row.link_clicks_7d) > 0
  )
  const hasCurrentMomentValues = Boolean(
    todayClicks || todayEvents || lastHour || adsToday || nowBasis
  )

  return {
    ...opsData,
    ...derived,
    snapshot,
    snapshotStale,
    sprintGoalRows,
    usedSessions,
    awsCostDaily,
    coreFunnelsByPlatform,
    funnelBases,
    DAILY_ACTIVE,
    dailyActivePlotW,
    dailyActivePlotH,
    dailyActiveWindowSignups,
    dailyActiveBase,
    dailyActiveCumulative,
    dailyActiveInflowByDate,
    dailyActiveDownloadsByDate,
    dailyActiveInflow,
    dailyActiveDownloads,
    dailyActiveMax,
    dailyActiveSlot,
    dailyActiveBarWidth,
    dailyActiveY,
    dailyActiveTicks,
    dailyActiveDayTicks,
    domains,
    health,
    consents,
    alarms,
    infraHint,
    signupWithTeam,
    adsHint,
    app,
    seo,
    play,
    kstYesterday,
    appYesterday,
    hasDailyAppActive,
    hasDailyAppSignups,
    hasDailyAppSeries,
    hasDailyCoach,
    DAILY_APP_ACTIVE_COLOR,
    DAILY_WEB_ACTIVE_COLOR,
    DAILY_COACH_COLOR,
    DAILY_APP_SIGNUP_COLOR,
    DAILY_DOWNLOAD_COLOR,
    funnelPlatforms,
    platformFunnelRows,
    reviewApp,
    reviewAppError,
    appAnalysisDaily,
    appAnalysisToday,
    appAnalysis7d,
    amplitude,
    amplitudeSteps,
    amplitudeDays,
    amplitudeFailures,
    amplitudeReplays,
    replayTime,
    amplitudeRealtimeTail,
    amplitudeRecentUsers,
    adsWindow7d,
    adsWindow7dError,
    adsWindow7dAvailable,
    funnelContents,
    adRows,
    trackedAdsCount,
    untrackedSpend7d,
    hasProfileLandingZero7d,
    hasCurrentMomentValues,
  }
}

export type AllPageData = ReturnType<typeof deriveAllPage>

