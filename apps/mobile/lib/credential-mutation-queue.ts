import { createAccountEvents } from './account-events.ts';
import type { AuthUser } from './api.ts';
import type { AuthCredentialRecord, createAuthCredentialStore } from './auth-credentials.ts';

export type CredentialExpectation = {
  authSessionEpoch: number;
  refreshToken: string | null;
};

export type RefreshCommitResult =
  | 'refreshed'
  | 'principal_changed'
  | 'stale';

/**
 * 인증 credential의 메모리 공개와 persistence 변경을 하나의 FIFO queue로 직렬화한다.
 * login·clear는 호출 시점에 session boundary를 예약해 실행 중인 refresh도 즉시 stale로 만든다.
 */
export function createCredentialMutationQueue(
  persistence: ReturnType<typeof createAuthCredentialStore>,
) {
  let credential: AuthCredentialRecord | null = null;
  let loaded = false;
  let authSessionEpoch = 0;
  let requestedGeneration = 0;
  let committedGeneration = 0;
  let mutationTail: Promise<void> = Promise.resolve();

  const cleared = createAccountEvents();
  const storedUserChanged = createAccountEvents<[AuthUser]>();

  function enqueue<T>(mutation: () => Promise<T>): Promise<T> {
    const queued = mutationTail.then(mutation, mutation);
    mutationTail = queued.then(
      () => undefined,
      () => undefined,
    );
    return queued;
  }

  function visibleCredential(): AuthCredentialRecord | null {
    return requestedGeneration === committedGeneration ? credential : null;
  }

  function matches(expectation: CredentialExpectation): boolean {
    return (
      authSessionEpoch === expectation.authSessionEpoch &&
      (visibleCredential()?.refreshToken ?? null) === expectation.refreshToken
    );
  }

  function reserveAuthSessionBoundary(): number {
    requestedGeneration += 1;
    authSessionEpoch += 1;
    return requestedGeneration;
  }

  async function loadTokens(): Promise<boolean> {
    if (loaded) return visibleCredential() !== null;
    const expectedGeneration = requestedGeneration;
    return enqueue(async () => {
      if (loaded) return visibleCredential() !== null;
      let restored: AuthCredentialRecord | null;
      try {
        restored = await persistence.load();
      } catch {
        restored = null;
      }
      if (expectedGeneration !== requestedGeneration) return false;
      credential = restored;
      committedGeneration = expectedGeneration;
      loaded = true;
      return restored !== null;
    });
  }

  async function waitForCredentialReady(): Promise<void> {
    while (!loaded) await loadTokens();
  }

  function setLoginTokens(
    accessToken: string,
    refreshToken: string,
    user: AuthUser,
  ): Promise<boolean> {
    const generation = reserveAuthSessionBoundary();
    return enqueue(async () => {
      if (generation !== requestedGeneration) return false;
      const saved = await persistence.save(accessToken, refreshToken, user);
      if (generation !== requestedGeneration) {
        await persistence.clear();
        return false;
      }
      credential = saved;
      committedGeneration = generation;
      loaded = true;
      return true;
    });
  }

  function commitRefresh(
    accessToken: string,
    refreshToken: string,
    expectation: CredentialExpectation,
  ): Promise<RefreshCommitResult> {
    return enqueue(async () => {
      if (!matches(expectation)) return 'stale';
      const current = visibleCredential();
      if (!current) return 'stale';

      const saved = await persistence.saveRefreshed(
        accessToken,
        refreshToken,
        current.user,
      );
      if (!matches(expectation)) {
        await persistence.clear();
        return 'stale';
      }

      const principalChanged = current.user.id !== saved.user.id;
      if (principalChanged) {
        authSessionEpoch += 1;
        requestedGeneration += 1;
        committedGeneration = requestedGeneration;
      }
      credential = saved;
      loaded = true;

      if (principalChanged) {
        storedUserChanged.emit(saved.user);
        return 'principal_changed';
      }
      return 'refreshed';
    });
  }

  function clearTokens(): Promise<boolean> {
    const generation = reserveAuthSessionBoundary();
    return enqueue(async () => {
      try {
        await persistence.clear();
      } catch {
        // persistence 삭제 실패와 관계없이 최신 generation의 메모리 세션은 비운다.
      }
      if (generation !== requestedGeneration) return false;
      credential = null;
      committedGeneration = generation;
      loaded = true;
      cleared.emit();
      return true;
    });
  }

  function clearTokensIfCurrent(
    expectation: CredentialExpectation,
  ): Promise<boolean> {
    if (!loaded || !matches(expectation)) return Promise.resolve(false);
    return clearTokens();
  }

  return {
    loadTokens,
    waitForCredentialReady,
    getAccessToken: () => visibleCredential()?.accessToken ?? null,
    getRefreshToken: () => visibleCredential()?.refreshToken ?? null,
    getStoredUser: () => visibleCredential()?.user ?? null,
    // 로그인·로그아웃 경계. 같은 사람의 토큰만 갱신할 때는 바뀌지 않는다.
    getAuthSessionEpoch: () => authSessionEpoch,
    onTokensCleared: cleared.subscribe,
    onStoredUserChanged: storedUserChanged.subscribe,
    setLoginTokens,
    commitRefresh,
    clearTokens,
    clearTokensIfCurrent,
  };
}
