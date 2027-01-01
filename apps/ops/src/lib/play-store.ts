/** Play Console 설치 보고서. 하루 한 번 올라오고 며칠 늦어서, 7일은 오늘이 아니라 보고서의 마지막 날짜로 끝난다. */
import { num, type SnapshotLike } from './snapshot'

export function derivePlay(section: SnapshotLike['sections'][string]) {
  const data = section?.ok && section.data && typeof section.data === 'object' ? section.data : null
  return {
    error: data ? null : section ? section.error ?? '수집 안 함' : '수집기가 아직 이 구역을 보내지 않는다',
    latestDate: (data?.installs?.latest_date || null) as string | null,
    installs7: num(data?.installs?.d7?.installs),
  }
}
