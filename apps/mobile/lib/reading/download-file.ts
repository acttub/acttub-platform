import { File } from 'expo-file-system';

/** 받는 중인 파일(자리 → 끝나면 그 자리). 같은 자리를 또 부르면 새로 받지 않고 함께 기다린다. */
const inFlight = new Map<string, Promise<string>>();

/**
 * 주소의 파일을 정한 자리에 받는다. 받는 동안에는 `.part` 에 쓰고 다 받은 뒤에만 제자리로 옮긴다 — 안드로이드는 받는 대로 그 자리에
 * 써서, 덜 받은 파일이나 받다 앱이 꺼진 파일이 완성본으로 보였다. 부르는 쪽이 기다리기를 그만둬도 받기는 끝까지 간다.
 */
export function downloadFile(url: string, out: File): Promise<string> {
  const already = inFlight.get(out.uri);
  if (already) return already;
  const work = (async () => {
    const uri = out.uri;
    const part = new File(`${uri}.part`);
    if (part.exists) part.delete();
    try {
      await File.downloadFileAsync(url, part);
      part.moveSync(out);
      return uri;
    } catch (e) {
      try {
        if (part.exists) part.delete();
      } catch {
        // 못 지운 조각은 다음에 받을 때 지운다.
      }
      throw e;
    }
  })().finally(() => inFlight.delete(out.uri));
  inFlight.set(out.uri, work);
  return work;
}
