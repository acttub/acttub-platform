import { isIPv6 } from 'node:net'

/**
 * 로그인 시도 제한. 방문자마다 10분에 10번 틀리면 그 뒤 10분은 맞는 비밀번호도 받지 않는다.
 * 모두를 함께 잠그지는 않는다 — 누가 일부러 틀려서 팀을 막을 수 있다. ops 는 컨테이너 하나라 메모리에만 둔다.
 */
const MAX_FAILURES = 10
const WINDOW_MS = 10 * 60_000
/** 주소를 바꿔 가며 틀려도 기록이 메모리를 채우지 못하게 한다. 넘으면 오래된 것부터 버린다. */
const MAX_VISITORS = 50_000

type Entry = { failures: number; until: number }
/** 넣은 순서가 곧 끝나는 순서다(모두 같은 10분). 그래서 앞에서부터 지우면 된다. */
const entries = new Map<string, Entry>()

/** 방문자 주소. Cloudflare 가 붙인 값만 믿는다 — X-Forwarded-For 의 왼쪽은 방문자가 지어 보낼 수 있다. */
export function visitorOf(headers: Headers): string {
  return network(headers.get('cf-connecting-ip')?.trim() || headers.get('x-forwarded-for')?.split(',').at(-1)?.trim() || 'direct')
}

/**
 * IPv6 는 한 회선이 앞 네 묶음 아래의 주소를 모두 받고, 싼 서버나 무료 터널은 앞 세 묶음(/48)을 통째로 받는다. 뒷자리만 바꿔 제한을
 * 피하지 못하게 앞 세 묶음을 한 방문자로 본다. 팀 몇 명만 들어오는 화면이라 넓게 묶어도 남과 섞이지 않는다.
 */
function network(address: string): string {
  if (!isIPv6(address) || address.includes('.')) return address
  const [left = [], right = []] = address.split('::').map((half) => (half ? half.split(':') : []))
  const groups = address.includes('::') ? [...left, ...Array<string>(8 - left.length - right.length).fill('0'), ...right] : left
  return groups.slice(0, 3).map((group) => Number.parseInt(group, 16).toString(16)).join(':')
}

export function isBlocked(key: string, now = Date.now()): boolean {
  const entry = entries.get(key)
  return Boolean(entry && entry.until > now && entry.failures >= MAX_FAILURES)
}

export function recordFailure(key: string, now = Date.now()): void {
  for (const [old, entry] of entries) {
    if (entry.until > now && entries.size < MAX_VISITORS) break
    entries.delete(old)
  }
  const entry = entries.get(key) ?? { failures: 0, until: now + WINDOW_MS }
  entry.failures += 1
  if (entry.failures === MAX_FAILURES) {
    // 막는 10분은 열 번째로 틀린 때부터 다시 센다.
    entries.delete(key)
    entry.until = now + WINDOW_MS
  }
  entries.set(key, entry)
}

export const clearFailures = (key: string): void => { entries.delete(key) }
export const trackedVisitors = (): number => entries.size
