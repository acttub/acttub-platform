import { deviceStorage } from './device-storage.ts';

/**
 * 가입 경로와 기기 ID는 각각 자기 저장 키와 대기열을 쓴다. 계정 변경도 대기열 안에서 반영한다.
 * 앞선 전송이 실패해도 다음 확인·재시도가 이어지고, 한쪽이 느려도 다른 쪽을 기다리지 않는다.
 */
export function createSignupTracker<State>(
  key: string,
  parse: (raw: string | null) => State,
  sendPending: (state: State, userId: string | null) => Promise<void>,
) {
  const storage = deviceStorage();
  let currentUserId: string | null = null;
  let chain = Promise.resolve();

  function serial(task: () => Promise<void>, userId?: string | null) {
    chain = chain.then(() => {
      if (userId !== undefined) currentUserId = userId;
      return task();
    }).catch(() => undefined);
    return chain;
  }

  const load = async () => parse(await storage.getItem(key));
  const save = async (state: State) => {
    await storage.setItem(key, JSON.stringify(state));
  };
  const flush = (state: State) => sendPending(state, currentUserId);

  return {
    serial, load, save, flush,
    /** 로그인한 계정을 확인했다. 로그아웃은 null이다. */
    accountResolved(userId: string | null) {
      return serial(async () => { await flush(await load()); }, userId);
    },
    /** 앞서 보내지 못했으면 지금 로그인한 계정으로 다시 보낸다. */
    retry: () => serial(async () => flush(await load())),
  };
}
