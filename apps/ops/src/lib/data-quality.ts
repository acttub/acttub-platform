/** 시스템 화면의 데이터 품질과 구역별 수집 상태. */
import { list, sum } from './rows'
import { dataOf, num, type Level, type SnapshotLike } from './snapshot'

/** 소스끼리 어긋나는 곳. */
export function deriveDataQuality(snapshot: SnapshotLike) {
  const [core, edge, funnel] = ['core', 'edge', 'funnel'].map((name) => dataOf(snapshot, name))
  const cloudflare = num(edge?.yesterday?.devices)
  const ga = num(list(funnel?.visits).find((row) => row.host === 'acttub.com')?.yesterday_users)
  const endless = sum(list(core?.close_reasons).filter((row) => ['진행 중', '사유 없음'].includes(row.reason)).map((row) => num(row.count) ?? 0))
  const found: [bad: boolean, level: Level, title: string, detail: string][] = [
    [cloudflare !== null && ga !== null && cloudflare > Math.max(10, ga * 5), 'warn', `어제 웹 방문 Cloudflare ${cloudflare}대 · GA4 ${ga}명`,
      'Cloudflare 는 IP 수라 봇·크롤러가 섞이고 GA4 는 동의한 사람만 센다. 둘 다 추세만 본다'],
    [endless > 0, 'info', `코치 대화 ${endless}건이 종료 사유 없음/진행 중`,
      '끝나지 않은 대화가 영원히 "진행 중"으로 남는다. v2는 열린 채 남은 대화를 "대화 중 멈춤"으로 센다(백업 직전에 시작한 대화도 섞일 수 있다)'],
    [num(core?.gap_stated?.all) === 0, 'info', '자기 문장(놓친 생각 말함) 전 기간 0',
      '지금 코치 흐름에서 기록되지 않는 것으로 보인다 · SOMA-510 측정 전에 기록 경로 확인'],
  ]
  return found.filter(([bad]) => bad).map(([, level, title, detail]) => ({ level, title, detail }))
}

/** 구역별 수집 상태. 구역이 스스로 적은 기준 시각이 없으면 수집본의 시각을 쓴다. */
export const deriveCollection = (snapshot: SnapshotLike) => Object.entries(snapshot.sections).map(([name, section]) => {
  const own = [section?.data?.fetched_at, section?.data?.as_of, section?.data?.today_fetched_at].find((at) => typeof at === 'string')
  return { name, ok: Boolean(section?.ok), error: section?.error ?? null, at: section?.ok ? own ?? snapshot.generated_at : null }
})
