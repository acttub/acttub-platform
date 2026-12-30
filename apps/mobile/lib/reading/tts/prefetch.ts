import { speechKey } from './speech-key.ts';

/**
 * 상대 대사를 미리 만들어 두는 큐 (SOMA-547).
 *
 * <p>음성 만들기는 폰 안에서 돈다. 대사 6초짜리가 4초쯤 걸리는데, 지금까지는 상대 차례가
 * <b>와서야</b> 만들기 시작해서 그 시간이 그대로 멈춤으로 보였다. 만드는 속도는 더 빠르게 할
 * 수 없다고 실기기에서 확인했으므로, 속도가 아니라 <b>순서</b>를 바꾼다 — 읽는 동안 다음 줄을
 * 미리 만들어 둔다.
 *
 * <p><b>한 번에 한 줄만 만든다.</b> 여럿을 동시에 만들면 CPU 를 나눠 가져 전부 느려지고,
 * 정작 지금 필요한 줄이 가장 늦게 나온다.
 *
 * <p>서버에서 받기와 기기 안에서 만들기가 같은 대기열을 쓴다.
 */

/**
 * 소리 낼 조각 하나. 글·목소리·말(SOMA-751)이 같으면 같은 음성이다. 서버 음성은 글 대신 줄 id 와 그 줄의 조각 번호로 요청한다.
 */
export type SpeechLine = { text: string; preset: string; lang: string; lineId: string; part: number };

type SpeechQueueOptions = {
  /** 한 줄을 만들어 파일로 남기고 그 자리를 돌려준다. */
  synthesize: (line: SpeechLine, key: string) => Promise<string>;
  variant: string;
  steps: number;
  speed: number;
};

export type SpeechQueue = ReturnType<typeof createSpeechQueue>;

export function createSpeechQueue({ synthesize, variant, steps, speed }: SpeechQueueOptions) {
  const done = new Map<string, string>();
  const inFlight = new Map<string, Promise<string | null>>();
  let pending: SpeechLine[] = [];
  let running: Promise<void> | null = null;
  let cancelled = false;

  const keyOf = ({ text, lang, preset }: SpeechLine) => speechKey({ text, locale: lang, preset, variant, steps, speed });
  const worth = (line: SpeechLine) => line.text.trim().length > 0 && !done.has(keyOf(line));

  function pump(): void {
    if (running || cancelled) return;
    // 앞 소리를 만드는 동안 순서가 바뀌거나 같은 대사를 이미 만들었을 수 있다.
    let next = pending.shift();
    while (next && !worth(next)) next = pending.shift();
    if (!next) return;
    running = makeOne(next).then(() => {
      running = null;
      pump();
    });
  }

  function makeOne(line: SpeechLine): Promise<string | null> {
    const key = keyOf(line);
    const already = inFlight.get(key);
    if (already) return already;
    const work = synthesize(line, key)
      .then((uri) => {
        done.set(key, uri);
        return uri;
      })
      .catch(() => null) // 한 줄이 실패해도 큐는 멈추지 않는다 — 그 줄만 제때 못 쓴다.
      .finally(() => {
        inFlight.delete(key);
      });
    inFlight.set(key, work);
    return work;
  }

  return {
    /** 앞으로 읽을 순서를 새로 잡는다. */
    prime(lines: readonly SpeechLine[]) {
      if (cancelled) return;
      pending = lines.filter(worth);
      pump();
    },
    /** 만들어 뒀거나 지금 만드는 소리만 기다린다. */
    async take(line: SpeechLine) {
      const key = keyOf(line);
      const ready = done.get(key);
      if (ready) return ready;
      const making = inFlight.get(key);
      return making ? await making : null;
    },
    /** 못 따라온 줄은 지금 만든다. 같은 배역이 중간에 기기 목소리로 바뀌지 않게 한다(SOMA-912). */
    async make(line: SpeechLine) {
      if (!line.text.trim()) return null;
      return done.get(keyOf(line)) ?? (await makeOne(line));
    },
    /** 재생에 실패해 지운 파일은 같은 대사가 와도 다시 꺼내지 않는다. */
    forget(uri: string) {
      for (const [key, value] of done) if (value === uri) done.delete(key);
    },
    cancel() {
      cancelled = true;
      pending = [];
    },
    async settled() {
      // 지금 것만 기다린다. 끝나는 순간 다음 줄이 시작되므로, 전부 끝날 때까지 따라가면
      // 아직 아무도 만들어 주지 않은 줄에서 영영 못 빠져나온다.
      await running;
    },
  };
}
