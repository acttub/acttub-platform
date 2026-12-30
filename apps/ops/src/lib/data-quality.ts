/** 시스템 화면의 데이터 품질과 구역별 수집 상태. */
import { dataOf, num, type Level, type SnapshotLike } from './snapshot'

/** 소스끼리 어긋나는 곳 — 시스템 페이지의 "데이터 품질" 목록. */
export function deriveDataQuality(snapshot: SnapshotLike) {
  const out: Array<{ level: Level; title: string; detail: string }> = []
  const core = dataOf(snapshot, 'core')
  const edge = dataOf(snapshot, 'edge')
  const funnel = dataOf(snapshot, 'funnel')
  const cfYesterday = num(edge?.yesterday?.devices)
  const gaYesterday = Array.isArray(funnel?.visits)
    ? num(funnel.visits.find((row: any) => row?.host === 'acttub.com')?.yesterday_users)
    : null
  if (cfYesterday !== null && gaYesterday !== null && cfYesterday > Math.max(10, gaYesterday * 5)) {
    out.push({ level: 'warn', title: `어제 웹 방문 Cloudflare ${cfYesterday}대 · GA4 ${gaYesterday}명`, detail: 'Cloudflare 는 IP 수라 봇·크롤러가 섞이고 GA4 는 동의한 사람만 센다. 둘 다 추세만 본다' })
  }
  const nullReasons = Array.isArray(core?.close_reasons)
    ? core.close_reasons.filter((row: any) => row?.reason === '진행 중' || row?.reason === '사유 없음').reduce((sum: number, row: any) => sum + (num(row.count) ?? 0), 0)
    : 0
  if (nullReasons > 0) {
    out.push({ level: 'info', title: `코치 대화 ${nullReasons}건이 종료 사유 없음/진행 중`, detail: '끝나지 않은 대화가 영원히 "진행 중"으로 남는다. v2는 열린 채 남은 대화를 "대화 중 멈춤"으로 센다(백업 직전에 시작한 대화도 섞일 수 있다)' })
  }
  if (core?.gap_stated && num(core.gap_stated.all) === 0) {
    out.push({ level: 'info', title: '자기 문장(놓친 생각 말함) 전 기간 0', detail: '지금 코치 흐름에서 기록되지 않는 것으로 보인다 · SOMA-510 측정 전에 기록 경로 확인' })
  }
  return out
}

/** 구역별 수집 상태 — 시스템 페이지. */
export function deriveCollection(snapshot: SnapshotLike) {
  const stamp = (data: any): string | null => {
    for (const key of ['fetched_at', 'as_of', 'today_fetched_at']) if (typeof data?.[key] === 'string') return data[key]
    return null
  }
  return Object.entries(snapshot.sections).map(([name, section]) => ({
    name,
    ok: Boolean(section?.ok),
    error: section?.error ?? null,
    at: section?.ok ? stamp(section.data) ?? snapshot.generated_at : null,
  }))
}
