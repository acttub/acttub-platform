import { useEffect, useState } from "react";

import { errorMessage } from "../api/v2/errors";

/** `idle` 은 아직 물을 것이 없다(key 가 null). */
type Asking<T> = { state: "idle" | "loading"; data: T | null };
type Answer<T> =
  | Asking<T>
  /** `receivedAt` 은 답이 온 시각이다. 화면을 빌드 때 만들어 두어 서버 시각이 없으므로 "3시간 전"·"마감 D-2" 를 이것으로 잰다. */
  | { state: "ready"; data: T; receivedAt: number }
  | { state: "failed"; data: T | null; message: string; cause: unknown };

/** 조회 하나의 상태. `data` 는 마지막으로 받은 답이라 같은 것을 다시 묻는 동안과 실패한 뒤에도 남는다. `retry` 는 같은 것을 다시 묻는다. */
export type Resource<T> = Answer<T> & { retry: () => void };

const asking = <T>(key: string | null, data: T | null): Asking<T> => ({ state: key === null ? "idle" : "loading", data });

/**
 * 서버에서 하나를 읽어 화면에 그리는 일. 화면을 떠난 뒤나 key 가 바뀐 뒤에 온 답과 실패는 버린다.
 *
 * @param key 무엇을 묻는가. 바뀌면 옛 답을 버리고 다시 묻는다. `null` 이면 묻지 않는다.
 * @param load 실제로 묻는 일. 부르는 자리가 렌더마다 새 함수를 주므로 바뀌어도 다시 묻지 않는다. 그래서 `key` 와 `signal` 밖의 것을 보지 않아야 한다.
 * @param fallbackMessage 오류에 읽을 문구가 없을 때 화면에 보일 말.
 * @param initial 웹 서버가 HTML 에 실어 준 답. 있으면 다시 묻기 전에는 묻지 않는다.
 */
export function useResource<T>(
  key: string | null,
  load: (key: string, signal: AbortSignal) => Promise<T>,
  fallbackMessage: string,
  initial: T | null = null,
): Resource<T> {
  const [answer, setAnswer] = useState<Answer<T>>(() =>
    initial === null ? asking(key, null) : { state: "ready", data: initial, receivedAt: Date.now() },
  );
  const [asked, setAsked] = useState(key);
  const [attempt, setAttempt] = useState(0);

  // 키가 바뀐 그 렌더에서 되돌린다. 이펙트에서 하면 옛 답이 한 프레임 그려진다.
  if (key !== asked) {
    setAsked(key);
    setAnswer(asking(key, null));
  }

  useEffect(() => {
    if (key === null || answer.state === "ready") return;
    const controller = new AbortController();
    const settle = (next: Answer<T>) => {
      if (!controller.signal.aborted) setAnswer(next);
    };
    load(key, controller.signal).then(
      (data) => settle({ state: "ready", data, receivedAt: Date.now() }),
      (cause) => settle({ state: "failed", data: answer.data, message: errorMessage(cause, fallbackMessage), cause }),
    );
    return () => controller.abort();
    // 부르는 자리의 새 함수(load)를 실으면 렌더마다 앞의 조회를 취소하고 다시 묻는다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, attempt]);

  const retry = () => {
    setAnswer(asking(key, answer.data));
    setAttempt(attempt + 1);
  };
  return { ...answer, retry };
}
