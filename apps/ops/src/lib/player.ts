/** 영상·녹음 재생(브라우저). 누를 때마다 10분짜리 주소를 새로 받는다. */
export async function requestUrl(kind: string, id: string, fallback = '재생 주소를 발급하지 못했습니다.'): Promise<string> {
  const response = await fetch(`/ops/${kind}-playback.json?id=${encodeURIComponent(id)}`, { credentials: 'same-origin', cache: 'no-store' }).catch(() => null)
  const payload = await response?.json().catch(() => null)
  if (!response?.ok || !payload?.playback_url) throw new Error(payload?.error ?? fallback)
  return payload.playback_url
}
