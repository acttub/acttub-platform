/** 이상 신호. */
import { DAY, kstHm } from './days'
import { coreClock, dataOf, num, type Level, type SessionRow, type SnapshotLike } from './snapshot'

export type Alert = { level: Level; title: string; detail: string; action?: string }

export function deriveAlerts(snapshot: SnapshotLike, baseAlarms: string[] = [], now = Date.now()): Alert[] {
  const alerts: Alert[] = []
  const clock = coreClock(snapshot)
  const generated = new Date(snapshot.generated_at).getTime()
  if (!Number.isNaN(generated) && now - generated > 45 * 60 * 1000) {
    alerts.push({ level: 'bad', title: '수집이 멈췄다', detail: `마지막 수집 ${kstHm(snapshot.generated_at)} · 15분마다 돌아야 한다`, action: '시스템 → 수집 상태 확인, 수집기(ops-collect) 로그' })
  }
  const coreData = dataOf(snapshot, 'core')
  if (typeof coreData?.live_error === 'string') {
    alerts.push({ level: 'warn', title: '운영 DB 바로 읽기 실패 · 백업 값을 보는 중', detail: `${coreData.live_error} · 숫자가 ${clock.source}다`, action: '운영 API /v2/admin/ops-core 와 서버 .env 의 ADMIN_OPS_TOKEN 확인' })
  }
  if (!Number.isNaN(clock.asOfMs) && now - clock.asOfMs > 30 * 60 * 60 * 1000) {
    alerts.push({ level: 'warn', title: 'DB 백업이 오래됐다', detail: `${clock.source} · 하루 한 번 새로 떠야 한다`, action: '홈서버 백업 작업 확인' })
  }
  for (const alarm of baseAlarms) {
    alerts.push({ level: /미연결|실패|이상|못 읽음/.test(alarm) ? 'bad' : 'warn', title: alarm, detail: '기존 감시 항목', action: '시스템 페이지' })
  }

  // 앱이 센 분석 실패와 서버가 기록한 실패가 다르면 — 서버에 닿기 전에 끊긴 실패다.
  const app = dataOf(snapshot, 'app')
  const appFailed = num(app?.analysis?.d7?.failed)
  const core = dataOf(snapshot, 'core')
  const allRows: SessionRow[] = Array.isArray(core?.sessions) ? core.sessions : []
  const serverFailed = allRows.filter(
    (row) => row?.status === 'failed' && clock.asOfMs - new Date(row.created_at).getTime() <= 7 * DAY
  ).length
  if (appFailed !== null && appFailed > serverFailed) {
    alerts.push({
      level: 'bad',
      title: `앱 분석 실패 ${appFailed}건 · 서버 기록은 ${serverFailed}건`,
      detail: '최근 7일 GA4 앱 이벤트(analysis_failed) 기준 · 서버에 닿기 전에 실패했거나 팀 테스트가 섞였다',
      action: 'GA4 DebugView/앱 로그에서 실패 사유 확인',
    })
  }

  const play = snapshot.sections.play
  if (play && !play.ok) {
    alerts.push({ level: 'warn', title: 'Play 스토어 지표 미연결', detail: String(play.error ?? ''), action: 'Play Console에서 서비스 계정 권한 확인' })
  }
  const tokens = dataOf(snapshot, 'tokens')
  for (const token of Array.isArray(tokens?.items) ? tokens.items : []) {
    if (num(token?.days_remaining) !== null && token.days_remaining <= 14) {
      alerts.push({ level: 'bad', title: `${token.name} ${token.days_remaining}일 뒤 만료`, detail: '만료되면 화면이 조용히 옛 숫자에 멈춘다', action: 'README "토큰이 만료되면"' })
    }
  }
  const order: Record<Level, number> = { bad: 0, warn: 1, info: 2, good: 3 }
  const seen = new Set<string>()
  return alerts
    .filter((alert) => (seen.has(alert.title) ? false : (seen.add(alert.title), true)))
    .sort((a, b) => order[a.level] - order[b.level])
}

/** 개요가 통합 지표 말고 따로 쓰는 것 — 경보와 앱 설치. */
export function deriveV2(snapshot: SnapshotLike, baseAlarms: string[] = [], now = Date.now()) {
  const app = dataOf(snapshot, 'app')
  return {
    clock: coreClock(snapshot),
    alerts: deriveAlerts(snapshot, baseAlarms, now),
    installs7: num(app?.installs?.first_open_7d),
    installs28: num(app?.installs?.first_open_28d),
  }
}
