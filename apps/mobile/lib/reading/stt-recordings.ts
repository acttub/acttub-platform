/**
 * 인식기 녹음 파일을 줄마다 따로 들고 있는다(reading.recording, SOMA-631). 인식기는 audioend 뒤에야 파일을 다
 * 쓰는데, 그걸 기다린 다음에 넘기면 자동 넘김이 느려진다. 그래서 내 차례가 끝나면 그 줄의 녹음을 떼어 내고
 * (detach) 곧바로 다음 줄로 넘긴다 — 떼어 낸 녹음은 뒤에서 audioend 를 기다린다. 다음 줄 듣기가 먼저 시작돼도
 * audioend 는 멈춘 순서대로 앞 줄 녹음에 붙는다.
 */
export const AUDIOEND_WAIT_MS = 1_500;

type Recording = { uri: string | null; ended: boolean; wake: (() => void) | null };

export function createRecordingTracker() {
  let current: Recording | null = null;
  const ending: Recording[] = [];

  return {
    begin(persist: boolean) {
      current = persist ? { uri: null, ended: false, wake: null } : null;
    },
    stopping() {
      if (current && !current.ended && !ending.includes(current)) ending.push(current);
    },
    audioEnd(uri: string | null | undefined) {
      const rec = ending.shift() ?? current;
      if (!rec) return;
      if (uri) rec.uri = uri;
      rec.ended = true;
      rec.wake?.();
    },
    /** 녹음이 끝나기 전이면 다음 줄로 넘어간 뒤에 파일 주소를 받는다. */
    detach(): Promise<string | null> {
      const rec = current;
      current = null;
      if (!rec || rec.ended) return Promise.resolve(rec?.uri ?? null);
      return new Promise((resolve) => {
        // 시간을 넘겨도 대기 줄에는 남긴다 — 늦게 온 audioend 가 다음 줄 녹음에 붙지 않게.
        const done = () => {
          clearTimeout(timer);
          rec.wake = null;
          resolve(rec.uri);
        };
        const timer = setTimeout(done, AUDIOEND_WAIT_MS);
        rec.wake = done;
      });
    },
    discard() {
      const rec = current;
      current = null;
      if (!rec) return null;
      const at = ending.indexOf(rec);
      if (at >= 0) ending.splice(at, 1);
      return rec.uri;
    },
  };
}
