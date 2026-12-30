/** 이상 신호. */
import { DAY, kstHm } from './days'
import { at, list } from './rows'
import { coreClock, dataOf, num, type Level, type SnapshotLike } from './snapshot'

export type Alert = { level: Level; title: string; detail: string; action?: string }

const HOUR = 60 * 60 * 1000
const ORDER: Level[] = ['bad', 'warn', 'info', 'good']

export function deriveAlerts(snapshot: SnapshotLike, baseAlarms: string[] = [], now = Date.now()): Alert[] {
  const clock = coreClock(snapshot)
  const core = dataOf(snapshot, 'core')
  const { play } = snapshot.sections
  // 앱이 센 분석 실패와 서버가 기록한 실패가 다르면 — 서버에 닿기 전에 끊긴 실패다.
  const appFailed = num(dataOf(snapshot, 'app')?.analysis?.d7?.failed) ?? 0
  const serverFailed = list(core?.sessions).filter((row) => row.status === 'failed' && clock.asOfMs - at(row.created_at) <= 7 * DAY).length
  const expiring = list(dataOf(snapshot, 'tokens')?.items).filter((token) => (num(token.days_remaining) ?? Infinity) <= 14)

  const alerts: (Alert | false | undefined)[] = [
    now - at(snapshot.generated_at) > 0.75 * HOUR && {
      level: 'bad', title: '수집이 멈췄다', detail: `마지막 수집 ${kstHm(snapshot.generated_at)} · 15분마다 돌아야 한다`,
      action: '시스템 → 수집 상태 확인, 수집기(ops-collect) 로그',
    },
    typeof core?.live_error === 'string' && {
      level: 'warn', title: '운영 DB 바로 읽기 실패 · 백업 값을 보는 중', detail: `${core.live_error} · 숫자가 ${clock.source}다`,
      action: '운영 API /v2/admin/ops-core 와 서버 .env 의 ADMIN_OPS_TOKEN 확인',
    },
    now - clock.asOfMs > 30 * HOUR && {
      level: 'warn', title: 'DB 백업이 오래됐다', detail: `${clock.source} · 하루 한 번 새로 떠야 한다`, action: '홈서버 백업 작업 확인',
    },
    ...baseAlarms.map((title): Alert => ({
      level: /미연결|실패|이상|못 읽음/.test(title) ? 'bad' : 'warn', title, detail: '기존 감시 항목', action: '시스템 페이지',
    })),
    appFailed > serverFailed && {
      level: 'bad', title: `앱 분석 실패 ${appFailed}건 · 서버 기록은 ${serverFailed}건`,
      detail: '최근 7일 GA4 앱 이벤트(analysis_failed) 기준 · 서버에 닿기 전에 실패했거나 팀 테스트가 섞였다',
      action: 'GA4 DebugView/앱 로그에서 실패 사유 확인',
    },
    play && !play.ok && {
      level: 'warn', title: 'Play 스토어 지표 미연결', detail: String(play.error ?? ''), action: 'Play Console에서 서비스 계정 권한 확인',
    },
    ...expiring.map((token): Alert => ({
      level: 'bad', title: `${token.name} ${token.days_remaining}일 뒤 만료`, detail: '만료되면 화면이 조용히 옛 숫자에 멈춘다',
      action: 'README "토큰이 만료되면"',
    })),
  ]
  // 제목이 같은 것은 앞의 것만 남긴다.
  return alerts.filter((alert) => !!alert)
    .filter((alert, index, all) => all.findIndex((other) => other.title === alert.title) === index)
    .sort((a, b) => ORDER.indexOf(a.level) - ORDER.indexOf(b.level))
}
