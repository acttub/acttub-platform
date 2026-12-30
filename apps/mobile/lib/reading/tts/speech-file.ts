/**
 * 대본을 읽어 준 음성 합성 파일의 이름. 엔진이 문장마다 캐시 폴더에 하나씩 만들고, 탈퇴 때
 * 같은 모양으로 찾아 지운다(local-account-data) — 만드는 쪽과 찾는 쪽이 어긋나지 않게 한곳에 둔다.
 *
 * <p>이름이 두 가지다 (SOMA-547).
 * <ul>
 *   <li>`reading-<만든 시각>.wav` — 옛 이름. 같은 문장을 다시 읽어도 새 파일이 생겨 다시 쓸 수
 *       없었다. 기기에 남아 있는 옛 파일을 계속 찾아 지우려고 {@link isSpeechFileName} 이 받는다.
 *   <li>{@link speechScriptFileName} — 대본과 내용으로 짓는 지금 이름. 같은 문장·같은 설정이면
 *       같은 이름이라 다시 만들지 않고, 앞부분이 대본이라 그 대본만 골라 지울 수 있다.
 * </ul>
 */

/** 이름에 넣을 수 있게 다듬는다 — 파일 이름에 쓸 수 없는 글자를 없앤다. */
export function safeFilePart(value: string): string {
  return value.replace(/[^A-Za-z0-9_-]/g, '');
}

/** 대본 하나에 딸린 음성. 같은 대본·같은 내용이면 항상 같은 이름이다. */
export function speechScriptFileName(scriptId: string, key: string): string {
  return `reading-${safeFilePart(scriptId)}-${safeFilePart(key)}.wav`;
}

/** 이 대본이 만든 음성인가 — 대본을 지울 때 그 대본 것만 고른다. */
export function isSpeechFileOfScript(name: string, scriptId: string): boolean {
  return isSpeechFileName(name) && name.startsWith(`reading-${safeFilePart(scriptId)}-`);
}

/** 캐시 폴더의 리딩 목소리 파일(기기·서버·예시 음성)을 모두 합쳐 이만큼까지 둔다. */
export const VOICE_CACHE_MAX_BYTES = 200 * 1024 * 1024;

/**
 * 상한을 넘겨 지울 목소리 파일 — 만든 지 오래된 것부터. 지운 줄은 다음에 다시 만들거나 받는다. 받다 만 조각(`.part`)은 늘 지운다.
 * `reading-line-` 은 배우의 녹음이라 넣지 않는다 — 아직 못 올린 것일 수 있다(use-reading-stt 가 같은 폴더에 둔다).
 */
export function voiceFilesToDrop(files: readonly { name: string; bytes: number; madeAt: number }[], limit = VOICE_CACHE_MAX_BYTES): string[] {
  const voices = files.filter((f) => /^reading-(?!line-)[A-Za-z0-9_-]+\.[a-z0-9]+(\.part)?$/.test(f.name));
  let kept = 0;
  return voices
    .sort((a, b) => b.madeAt - a.madeAt)
    .filter((f) => f.name.endsWith('.part') || (kept += f.bytes) > limit)
    .map((f) => f.name);
}

export function isSpeechFileName(name: string): boolean {
  return /^reading-[A-Za-z0-9_-]+(?:-[A-Za-z0-9_-]+)?\.wav$/.test(name);
}
