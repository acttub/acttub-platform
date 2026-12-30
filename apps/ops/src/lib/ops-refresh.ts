/**
 * 새 스냅샷이 올라왔는지 30초마다 묻고(/ops/latest.json), 바뀌었으면 보던 화면을 다시 연다.
 * 카드가 많아 부분 갱신을 하려면 화면 전체를 클라이언트로 옮겨야 하는데, 그만큼 자주 바뀌지 않는다.
 */

/** 「5분 전」. 서버가 그릴 때와 브라우저가 고쳐 쓸 때 같은 문구를 쓴다. */
export function elapsed(value: string) {
  const parsed = new Date(value)
  const diff = Math.max(0, Date.now() - parsed.getTime())
  if (Number.isNaN(diff)) return '시각 확인 필요'
  const minutes = Math.floor(diff / 60_000)
  if (minutes < 1) return '방금'
  if (minutes < 60) return `${minutes}분 전`
  const hours = Math.floor(minutes / 60)
  if (hours < 48) return `${hours}시간 전`
  return `${Math.floor(hours / 24)}일 전`
}

/** 「다시 수집」을 누른 뒤 이 시간까지는 5초마다 묻고, 넘으면 수집이 안 된 것으로 알린다. */
const REQUEST_WAIT_MS = 90_000

/** 다시 열 주소. 고른 조건과 #칸 은 지키고, 끝난 수집 요청 표시만 지운다. */
export function refreshedUrl(href: string): string {
  const url = new URL(href)
  url.searchParams.delete('requested')
  return url.href
}

export function watchSnapshot() {
  const root = document.querySelector<HTMLElement>('[data-generated-at]')
  const renderedAt = root?.dataset.generatedAt
  if (!root || !renderedAt) return
  const requested = root.dataset.requested === '1'
  const started = Date.now()
  const waiting = () => requested && Date.now() - started < REQUEST_WAIT_MS
  let timer: ReturnType<typeof setTimeout> | undefined
  // 탭을 숨겼다 되돌아올 때 확인이 겹쳐 돌지 않게 한다.
  let inFlight = false

  const retint = () => {
    document.querySelectorAll('[data-elapsed]').forEach((clock) => { clock.textContent = elapsed(renderedAt) })
    const state = document.querySelector('[data-reroll-state]')
    if (requested && !waiting() && state) state.textContent = '수집 서버가 응답하지 않는다'
  }
  const schedule = () => {
    clearTimeout(timer)
    if (!document.hidden) timer = setTimeout(check, waiting() ? 5_000 : 30_000)
  }
  const check = async () => {
    if (inFlight) return
    inFlight = true
    try {
      // 답이 없는 요청을 그냥 기다리면 다음 확인이 예약되지 않아 조용히 멈춘다. 8초에 끊는다.
      const response = await fetch('/ops/latest.json', { cache: 'no-store', signal: AbortSignal.timeout(8_000) })
      const latest = response.ok ? (await response.json()).generated_at : null
      if (latest && latest !== renderedAt) {
        const next = refreshedUrl(location.href)
        // 주소가 그대로이고 #칸 만 있으면 replace 는 그 칸으로 움직이기만 한다. 그때는 새로고침한다.
        if (next === location.href) location.reload()
        else location.replace(next)
        return
      }
    } catch {
      // 잠깐 끊긴 것일 수 있어 다음 주기에 다시 묻는다.
    } finally {
      inFlight = false
    }
    retint()
    schedule()
  }

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) clearTimeout(timer)
    else void check()
  })
  retint()
  schedule()
}
