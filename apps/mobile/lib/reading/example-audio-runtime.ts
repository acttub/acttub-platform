import { File, Paths } from 'expo-file-system';

import { api } from '@/lib/api';
import { downloadFile } from '@/lib/reading/download-file';
import { exampleAudioFileName, normalizeExampleAudio, type ExampleAudio } from '@/lib/reading/example-audio';

// 임시 주소가 살아 있는 동안만 대본마다 기억한다. 예시가 아닌 대본(null)도 매번 묻지 않는다.
const MAX_AGE_MS = 10 * 60_000;
const memo = new Map<string, { at: number; value: ExampleAudio | null }>();
const inFlight = new Map<string, Promise<ExampleAudio | null>>();

/** 연습을 시작할 때(fresh)는 미리 듣기에서 받은 주소나 아직 오지 않은 답을 쓰지 않는다. */
export function loadExampleAudio(scriptId: string, { fresh = false } = {}): Promise<ExampleAudio | null> {
  if (!fresh) {
    const hit = memo.get(scriptId);
    if (hit && Date.now() - hit.at <= MAX_AGE_MS) return Promise.resolve(hit.value);
    const pending = inFlight.get(scriptId);
    if (pending) return pending;
  }
  const work = Promise.resolve()
    .then(() => api.getExampleAudio(scriptId))
    .then(normalizeExampleAudio, () => null)
    .then((value) => {
      memo.set(scriptId, { at: Date.now(), value });
      return value;
    })
    .finally(() => {
      if (inFlight.get(scriptId) === work) inFlight.delete(scriptId);
    });
  inFlight.set(scriptId, work);
  return work;
}

/** 한 줄을 받는 데 이보다 오래 걸리면 그 줄은 기기 목소리로 읽는다 — 재생이 끝없이 매달리지 않게. */
const DOWNLOAD_TIMEOUT_MS = 15_000;

/**
 * 예시 음성 한 줄의 기기 파일. 받아 둔 게 있으면 그대로, 아니면 임시 주소에서 캐시 폴더로 받는다. 스트리밍 대신 받는 것은
 * 실패를 바로 알아 기기 목소리로 넘어가기 위해서다(스트리밍은 끊기면 재생 끝 신호가 오지 않을 수 있다).
 */
export function exampleLineUri(audio: ExampleAudio, lineId: string): Promise<string> {
  const line = audio.lines.get(lineId);
  if (!line) return Promise.reject(new Error('no example audio for line'));
  const out = new File(Paths.cache, exampleAudioFileName(audio.exampleId, lineId, line.url));
  if (out.exists) return Promise.resolve(out.uri);
  let timer: ReturnType<typeof setTimeout> | null = null;
  return Promise.race([
    downloadFile(line.url, out),
    new Promise<string>((_, reject) => {
      timer = setTimeout(() => reject(new Error('example audio timeout')), DOWNLOAD_TIMEOUT_MS);
    }),
  ]).finally(() => {
    if (timer) clearTimeout(timer);
  });
}

/** 앞으로 읽을 줄을 차례로 미리 받아 둔다(실패는 무시 — 그 줄 차례에 다시 받거나 기기 목소리로 읽는다). */
export async function prefetchExampleLines(audio: ExampleAudio, lineIds: readonly string[], isCancelled: () => boolean = () => false): Promise<void> {
  for (const id of lineIds) {
    if (isCancelled()) return;
    if (!audio.lines.has(id)) continue;
    await exampleLineUri(audio, id).catch(() => undefined);
  }
}
