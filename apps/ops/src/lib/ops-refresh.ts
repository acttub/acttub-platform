/**
 * 새 스냅샷이 올라왔는지 30초마다 묻고(/ops/latest.json), 바뀌었으면 보던 화면을 다시 연다.
 * 카드가 많아 부분 갱신을 하려면 화면 전체를 클라이언트로 옮겨야 하는데, 그만큼 자주 바뀌지 않는다.
 */

/** 「5분 전」. 서버가 그릴 때와 브라우저가 고쳐 쓸 때 같은 문구를 쓴다. */
export function elapsed(value: string): string {
  const minutes = Math.floor((Date.now() - Date.parse(value)) / 60_000)
  const hours = Math.floor(minutes / 60)
  if (Number.isNaN(minutes)) return '시각 확인 필요'
  if (minutes < 1) return '방금'
  if (minutes < 60) return `${minutes}분 전`
  return hours < 48 ? `${hours}시간 전` : `${Math.floor(hours / 24)}일 전`
}

/** 다시 열 주소. 고른 조건과 #칸 은 지키고, 끝난 수집 요청 표시만 지운다. */
export function refreshedUrl(href: string): string {
  const url = new URL(href)
  url.searchParams.delete('requested')
  return url.href
}

/** 지난번에 그린 화면이 먼저 왔을 수 있다(page-memory.ts). 「5분 전」을 지금에 맞추고, 새로 그린 것이 있으면 바로 다시 연다. */
export async function reopenIfRedrawn() {
  const { ask } = document.body.dataset
  if (!ask) return
  // 크롬이 미리 그려 둔 화면이면 사람이 열 때 묻는다. 그 전에 다시 열면 크롬이 미리 그린 것을 버린다.
  if ((document as { prerendering?: boolean }).prerendering) await new Promise((opened) => document.addEventListener('prerenderingchange', opened, { once: true }))
  retime()
  const response = await fetch(ask, { cache: 'no-store', signal: AbortSignal.timeout(20_000) })
  if (response.ok && (await response.json()).changed) location.reload()
}

function retime() {
  const at = document.querySelector<HTMLElement>('[data-generated-at]')?.dataset.generatedAt
  if (at) document.querySelectorAll('[data-elapsed]').forEach((clock) => { clock.textContent = elapsed(at) })
}

export function watchSnapshot() {
  const { generatedAt, requested } = document.querySelector<HTMLElement>('[data-generated-at]')?.dataset ?? {}
  if (!generatedAt) return
  // 「다시 수집」을 누른 뒤 90초까지는 5초마다 묻고, 넘으면 수집이 안 된 것으로 알린다.
  const until = requested ? Date.now() + 90_000 : 0
  let timer: ReturnType<typeof setTimeout> | undefined
  // 탭을 숨겼다 되돌아올 때 확인이 겹쳐 돌지 않게 한다.
  let asking = false

  const wait = () => {
    retime()
    const state = document.querySelector('[data-reroll-state]')
    if (state && until && Date.now() >= until) state.textContent = '수집 서버가 응답하지 않는다'
    clearTimeout(timer)
    if (!document.hidden) timer = setTimeout(check, Date.now() < until ? 5_000 : 30_000)
  }
  const check = async () => {
    if (asking) return
    asking = true
    // 답이 없는 요청을 그냥 기다리면 다음 확인이 예약되지 않아 조용히 멈춘다. 8초에 끊는다. 실패는 잠깐 끊긴 것일 수 있어 넘긴다.
    const latest = await fetch('/ops/latest.json', { cache: 'no-store', signal: AbortSignal.timeout(8_000) })
      .then((response) => (response.ok ? response.json() : null)).catch(() => null)
    asking = false
    if (!latest?.generated_at || latest.generated_at === generatedAt) return wait()
    const next = refreshedUrl(location.href)
    // 주소가 그대로이고 #칸 만 있으면 replace 는 그 칸으로 움직이기만 한다. 그때는 새로고침한다.
    if (next === location.href) location.reload()
    else location.replace(next)
  }

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) clearTimeout(timer)
    else void check()
  })
  wait()
}
