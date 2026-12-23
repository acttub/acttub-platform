/**
 * 가명('배우 xxxxxxxx') → 프로필 이름. 세션 화면의 사용자 검색이 이름으로도 찾게 한다.
 *
 * 운영 API `GET /v2/admin/actor-names` 를 볼 때만 부르고, 이름은 스냅샷·저장소에 남기지 않는다
 * (스냅샷은 15분마다 커밋되어 git 이력에 영구히 남는다). 같은 서버 인스턴스에서 60초 동안만 재사용한다.
 * 실패는 던지지 않는다 — 이름 없이 가명 검색은 그대로 된다.
 */
import { acttubApiUrl } from './env'

const TTL_MS = 60_000
let cache: { at: number; names: Map<string, string> } | null = null

export function parseActorNames(payload: unknown): Map<string, string> {
  const names = new Map<string, string>()
  const actors = Array.isArray((payload as any)?.actors) ? (payload as any).actors : null
  if (!actors) throw new Error('운영 API actor-names 응답에 actors 가 없다')
  for (const row of actors) {
    const actor = String(row?.actor ?? '').trim().toLowerCase()
    const name = typeof row?.name === 'string' ? row.name.trim() : ''
    if (/^[0-9a-f]{8}$/.test(actor) && name) names.set(`배우 ${actor}`, name)
  }
  return names
}

export async function loadActorNames(token: string | undefined | null): Promise<{ names: Map<string, string>; error: string | null }> {
  if (cache && Date.now() - cache.at < TTL_MS) return { names: cache.names, error: null }
  if (!token) return { names: new Map(), error: 'ACTTUB_ADMIN_TOKEN 환경변수가 없다' }
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 10_000)
  try {
    const res = await fetch(acttubApiUrl('/v2/admin/actor-names'), {
      headers: { Authorization: `Bearer ${token}` },
      signal: controller.signal,
    })
    if (res.status === 404) throw new Error('운영 API에 이름 표 경로가 아직 없다(acttub-platform 배포 전)')
    if (!res.ok) throw new Error(`이름 표 API HTTP ${res.status}`)
    const names = parseActorNames(await res.json())
    cache = { at: Date.now(), names }
    return { names, error: null }
  } catch (error) {
    const message = error instanceof Error
      ? (error.name === 'AbortError' ? '이름 표 API 10초 초과' : error.message)
      : String(error)
    return { names: new Map(), error: message }
  } finally {
    clearTimeout(timer)
  }
}
