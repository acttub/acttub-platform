import { useCallback, useRef, useState } from "react";

import { errorMessage } from "../api/v2/errors";

/**
 * 누르면 도는 일 하나(보내기, 해지, 로그아웃). 도는 동안 다시 부르면 아무 일도 하지 않고, 새로 시작하면 앞의 오류를 지운다.
 *
 * @param work 할 일. 끝나고 다른 문서로 떠나면 "leaving" 을 돌려준다. 떠날 때까지 도는 중으로 두어 다시 누르지 못하게 한다.
 * @param failure 실패했을 때 보일 말(`errorMessage` 의 기본 문구). 오류를 보고 고르려면 함수로 주고, 조용히 끝내려면 null 을 준다.
 */
export function useTask<A extends unknown[]>(
  work: (...args: A) => Promise<void | "leaving">,
  failure: string | ((cause: unknown) => string | null),
) {
  const [state, setState] = useState<{ busy: boolean; error: string | null }>({ busy: false, error: null });
  // busy 는 다시 그려야 바뀐다. 그 전에 두 번 누른 것은 이것이 막는다.
  const running = useRef(false);

  const settle = useCallback((error: string | null) => {
    running.current = false;
    setState({ busy: false, error });
  }, []);
  // effect 에서도 부를 수 있게 늘 같은 함수를 준다.
  const reset = useCallback(() => settle(null), [settle]);

  async function run(...args: A) {
    if (running.current) return;
    running.current = true;
    setState({ busy: true, error: null });
    try {
      if ((await work(...args)) !== "leaving") settle(null);
    } catch (cause) {
      settle(typeof failure === "string" ? errorMessage(cause, failure) : failure(cause));
    }
  }

  return { ...state, run, reset };
}
