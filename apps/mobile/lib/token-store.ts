import AsyncStorage from '@react-native-async-storage/async-storage';
import * as SecureStore from 'expo-secure-store';

import { createAccountEvents } from '@/lib/account-events';
import { createAuthCredentialStore } from '@/lib/auth-credentials';
import type { AuthUser, ConsentDocument } from '@/lib/api';
import type { MaintenanceNotice } from '@/lib/api-request';
import {
  createCredentialMutationQueue,
  type CredentialExpectation,
  type RefreshCommitResult,
} from '@/lib/credential-mutation-queue';
import { clearLoginOnFreshInstall } from '@/lib/fresh-install';

/**
 * v2 인증 토큰(JWT) 저장소.
 * access/refresh 토큰을 SecureStore(키체인/keystore)에 두고, 앱 구동 중엔 메모리 캐시로 빠르게 읽는다.
 * 토큰이 비워질 때(로그아웃·refresh 실패) 구독자에게 알려 로그인 화면으로 게이트한다.
 */

/** 탈퇴 때 지우는 `acttub.` 밖에 둔다 — 지우지 못한 토큰이 있으면 탈퇴한 뒤에도 남아야 한다. */
const PENDING_CLEAR_KEY = 'device.pendingTokenClear';

const credentialStore = createAuthCredentialStore(
  {
    getItem: (key) => SecureStore.getItemAsync(key),
    setItem: (key, value) => SecureStore.setItemAsync(key, value),
    deleteItem: (key) => SecureStore.deleteItemAsync(key),
  },
  {
    isSet: async () => (await AsyncStorage.getItem(PENDING_CLEAR_KEY)) !== null,
    set: async () => AsyncStorage.setItem(PENDING_CLEAR_KEY, '1'),
    remove: async () => AsyncStorage.removeItem(PENDING_CLEAR_KEY),
  },
);

const credentialMutationQueue = createCredentialMutationQueue({
  ...credentialStore,
  load: async () => {
    await clearLoginOnFreshInstall(AsyncStorage, credentialStore.clear);
    return credentialStore.load();
  },
});

// 아래 두 알림은 저장소 작업과 같은 대기열에서만 보낸다. 갱신으로 계정이 바뀌었을 때도 마찬가지다.
export const {
  onTokensCleared, onStoredUserChanged,
  getAccessToken, getRefreshToken, getStoredUser, getAuthSessionEpoch,
} = credentialMutationQueue;

/** 보호 API의 403 consent_required에는 선택 문서까지 포함한 미결정 목록이 온다. */
const consent = createAccountEvents<[ConsentDocument[]]>();
export const onConsentRequired = consent.subscribe;
export function emitConsentRequired(pendingConsents: unknown[]): void {
  consent.emit(pendingConsents as ConsentDocument[]);
}

/** 보호 API가 403 profile_required로 막혔을 때. */
export const { subscribe: onProfileRequired, emit: emitProfileRequired } = createAccountEvents();

/** 서버가 426으로 답했을 때. */
export const { subscribe: onUpdateRequired, emit: emitUpdateRequired } = createAccountEvents();

/** 점검 Worker가 503 maintenance로 답했을 때. */
export const { subscribe: onMaintenance, emit: emitMaintenance } = createAccountEvents<[MaintenanceNotice]>();

/**
 * 다른 기기에서 탈퇴해도 액세스 토큰은 만료까지 형식상 유효해서 모든 보호 요청이 403으로 막힌다.
 * 401과 달리 갱신으로 풀 수 없으므로 세션을 끊어 내보낸다.
 */
export const { subscribe: onAccountDeactivated, emit: emitAccountDeactivated } = createAccountEvents();

/** 앱 시작 시 저장된 토큰을 메모리로 로드한다 (1회). */
export async function loadTokens(): Promise<boolean> {
  return credentialMutationQueue.loadTokens();
}

/** 보호 요청이 최초 SecureStore credential 복원을 관측한 뒤 시작되도록 한다. */
export async function waitForCredentialReady(): Promise<void> {
  await credentialMutationQueue.waitForCredentialReady();
}

export async function setTokens(
  access: string,
  refresh: string,
  user: AuthUser,
): Promise<boolean> {
  return credentialMutationQueue.setLoginTokens(access, refresh, user);
}

export async function commitRefreshedTokens(
  access: string,
  refresh: string,
  expectation: CredentialExpectation,
): Promise<RefreshCommitResult> {
  return credentialMutationQueue.commitRefresh(access, refresh, expectation);
}

export async function clearTokens(): Promise<void> {
  await credentialMutationQueue.clearTokens();
}

export async function clearTokensIfCurrent(
  expectation: CredentialExpectation,
): Promise<boolean> {
  return credentialMutationQueue.clearTokensIfCurrent(expectation);
}
