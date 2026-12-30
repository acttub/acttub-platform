import AsyncStorage from '@react-native-async-storage/async-storage';
import { act, render, screen, waitFor } from '@testing-library/react-native';
import { AppState, Text } from 'react-native';

import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { AuthProvider, useAuth } from '@/lib/auth';
import { logEvent, setAnalyticsUserId } from '@/lib/analytics';
import { consentGate } from '@/lib/consent-gate';
import type { LoginProvider } from '@/lib/login-flow';
import { lastProviderStore } from '@/lib/last-provider';
import { flushLibraryUploads, forgetRemovedVideos, resumeLibraryUploads } from '@/lib/library/library-runner';
import { clearAccountCache, clearLocalAccountData } from '@/lib/local-account-data';
import { flushNoteRatings } from '@/lib/note-rating';
import {
  cancelReminders,
  detachPushToken,
  forgetPushToken,
  syncNotificationsAfterGate,
  syncNotificationsOnForeground,
} from '@/lib/notifications';
import { readPassedGate, rememberPassedGate } from '@/lib/passed-gate';
import { currentFirstUseOwner } from '@/lib/practice/first-use-graduation';
import { saveUserName, setProviderNameHint } from '@/lib/profile';
import { disconnectProviders, providerAdapter, signOutProviders } from '@/lib/provider-sdk';
import { flushReadingRatings } from '@/lib/reading-rating';
import { runLegacyScriptMigrationOnce } from '@/lib/reading/legacy-migration-runner';
import { flushCompletionSaves } from '@/lib/reading/completion-saves';
import { flushRecordingUploads } from '@/lib/reading/recording-runner';
import { identifySignupAttributionAccount } from '@/lib/signup-attribution-runtime';

jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = require('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, ...storage, default: storage };
});
const mockSecured = new Map<string, string>();
jest.mock('expo-secure-store', () => ({
  getItemAsync: async (key: string) => mockSecured.get(key) ?? null,
  setItemAsync: async (key: string, value: string) => void mockSecured.set(key, value),
  deleteItemAsync: async (key: string) => void mockSecured.delete(key),
}));
jest.mock('@/lib/api', () => ({
  api: {
    consentEntry: jest.fn(),
    me: jest.fn(),
    authProviders: jest.fn(),
    login: jest.fn(),
    signup: jest.fn(),
    consentDocuments: jest.fn(),
    saveProfile: jest.fn(),
    logout: jest.fn(),
    deleteMe: jest.fn(),
  },
}));

// 기기 저장소 대신 메모리에 토큰을 두고, 서버 응답이 일으키는 알림을 시험에서 직접 보낸다.
jest.mock('@/lib/token-store', () => {
  const listeners: Record<string, Set<(arg?: unknown) => void>> = {
    cleared: new Set(),
    consent: new Set(),
    profile: new Set(),
    update: new Set(),
    maintenance: new Set(),
    deactivated: new Set(),
    user: new Set(),
  };
  const state: { access: string | null; refresh: string | null; user: unknown; commit: boolean } = {
    access: null,
    refresh: null,
    user: null,
    commit: true,
  };
  const subscribe = <T,>(set: Set<T>) => (fn: T) => {
    set.add(fn);
    return () => set.delete(fn);
  };
  return {
    mockTokenState: state,
    mockTokenListeners: listeners,
    loadTokens: jest.fn(async () => state.access !== null),
    getRefreshToken: () => state.refresh,
    getStoredUser: () => state.user,
    setTokens: jest.fn(async (access: string, refresh: string, user: unknown) => {
      if (!state.commit) return false;
      Object.assign(state, { access, refresh, user });
      return true;
    }),
    clearTokens: jest.fn(async () => {
      Object.assign(state, { access: null, refresh: null, user: null });
      for (const fn of listeners.cleared) fn();
    }),
    onTokensCleared: subscribe(listeners.cleared),
    onConsentRequired: subscribe(listeners.consent),
    onProfileRequired: subscribe(listeners.profile),
    onUpdateRequired: subscribe(listeners.update),
    onMaintenance: subscribe(listeners.maintenance),
    onAccountDeactivated: subscribe(listeners.deactivated),
    onStoredUserChanged: subscribe(listeners.user),
  };
});

jest.mock('@/lib/notifications', () => ({
  cancelReminders: jest.fn(async () => undefined),
  detachPushToken: jest.fn(async () => undefined),
  forgetPushToken: jest.fn(async () => undefined),
  syncNotificationsAfterGate: jest.fn(async () => undefined),
  syncNotificationsOnForeground: jest.fn(async () => undefined),
}));
jest.mock('@/lib/provider-sdk', () => ({
  providerAdapter: jest.fn(),
  signOutProviders: jest.fn(async () => undefined),
  disconnectProviders: jest.fn(async () => undefined),
}));
jest.mock('@/lib/signup-attribution-runtime', () => ({ identifySignupAttributionAccount: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn(), setAnalyticsUserId: jest.fn(async () => undefined) }));
jest.mock('@/lib/profile', () => ({
  saveUserName: jest.fn(async () => undefined),
  setProviderNameHint: jest.fn(),
}));
jest.mock('@/lib/local-account-data', () => ({
  clearAccountCache: jest.fn(async () => undefined),
  clearLocalAccountData: jest.fn(async () => undefined),
}));
jest.mock('@/lib/last-provider', () => ({
  lastProviderStore: { remember: jest.fn(async () => undefined), forget: jest.fn(async () => undefined) },
}));
jest.mock('@/lib/reading/legacy-migration-runner', () => ({ runLegacyScriptMigrationOnce: jest.fn(async () => undefined) }));
jest.mock('@/lib/note-rating', () => ({ flushNoteRatings: jest.fn(async () => undefined) }));
jest.mock('@/lib/reading-rating', () => ({ flushReadingRatings: jest.fn(async () => undefined) }));
jest.mock('@/lib/library/library-runner', () => ({
  flushLibraryUploads: jest.fn(async () => undefined),
  forgetRemovedVideos: jest.fn(async () => undefined),
  resumeLibraryUploads: jest.fn(async () => undefined),
}));
jest.mock('@/lib/reading/recording-runner', () => ({ flushRecordingUploads: jest.fn(async () => undefined) }));
jest.mock('@/lib/reading/completion-saves', () => ({ flushCompletionSaves: jest.fn(async () => undefined) }));

const { mockTokenState: tokens, mockTokenListeners: listeners } = jest.requireMock('@/lib/token-store');
const apiMock = api as unknown as Record<string, jest.Mock>;

const USER = { id: 'user-1', email: 'a@b.c', status: 'active' as const };
const allowedEntry = { entry_status: 'allowed', documents: [], pending: [] };
const decisionRequired = { entry_status: 'decision_required', documents: [], pending: [] };
const completeMe = {
  id: 'member-1',
  account_type: 'member',
  profile_complete: true,
  profile: { name: '  민지 ' },
};
const doc = (id: string, type: string, required: boolean) => ({ id, type, required, title: type, version: 1 });

let auth: ReturnType<typeof useAuth>;
function Probe() {
  auth = useAuth();
  return (
    <>
      <Text>{`status:${auth.status}`}</Text>
      <Text>{`user:${auth.user?.id ?? '-'}`}</Text>
      <Text>{`consent:${auth.consentEntry.status}`}</Text>
      <Text>{`blocked:${auth.consentBlocked}`}</Text>
      <Text>{`profile:${auth.profile.status}:${auth.profile.me?.id ?? '-'}`}</Text>
      <Text>{`signup:${auth.signup ? `${auth.signup.provider}/${auth.signup.documents.map(d => d.id).join(',')}` : '-'}`}</Text>
      <Text>{`update:${auth.updateRequired}`}</Text>
      <Text>{`maintenance:${auth.maintenance ? JSON.stringify(auth.maintenance) : '-'}`}</Text>
      <Text>{`notice:${auth.loginNotice ? JSON.stringify(auth.loginNotice) : '-'}`}</Text>
    </>
  );
}

const flush = () => act(async () => { for (let i = 0; i < 5; i += 1) await Promise.resolve(); });
const show = async () => {
  await render(
    <AuthProvider>
      <Probe />
    </AuthProvider>,
  );
  await flush();
};
const seen = (text: string) => expect(screen.getByText(text)).toBeOnTheScreen();

function expectAccountReads(count: number) {
  const consent = apiMock.consentEntry.mock.invocationCallOrder;
  const profile = apiMock.me.mock.invocationCallOrder;
  expect(consent).toHaveLength(count);
  expect(profile).toHaveLength(count);
  for (let i = 0; i < count; i++) {
    expect(consent[i]).toBeLessThan(profile[i]);
    if (i > 0) expect(profile[i - 1]).toBeLessThan(consent[i]);
  }
}

let appStateHandler: ((next: string) => void) | null;
beforeEach(async () => {
  jest.clearAllMocks();
  await AsyncStorage.clear();
  mockSecured.clear();
  Object.assign(tokens, { access: null, refresh: null, user: null, commit: true });
  apiMock.consentEntry.mockResolvedValue(allowedEntry);
  apiMock.me.mockResolvedValue(completeMe);
  appStateHandler = null;
  consentGate.open();
  jest.spyOn(AppState, 'addEventListener').mockImplementation(((_: string, handler: (next: string) => void) => {
    appStateHandler = handler;
    return { remove: () => { appStateHandler = null; } };
  }) as never);
});

test('저장된 토큰이 없으면 로그아웃 상태가 되고 남은 리마인드를 걷는다', async () => {
  await show();
  seen('status:signedOut');
  seen('user:-');
  expect(cancelReminders).toHaveBeenCalledTimes(1);
  expect(apiMock.consentEntry).not.toHaveBeenCalled();
});

test('저장된 세션이면 동의 판정과 프로필을 읽고, 게이트를 지나면 밀린 일을 보낸다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  await show();

  seen('status:signedIn');
  seen('user:user-1');
  seen('consent:allowed');
  seen('profile:complete:member-1');
  expectAccountReads(1);
  expect(saveUserName).toHaveBeenCalledWith('민지');
  expect(identifySignupAttributionAccount).toHaveBeenLastCalledWith('member-1');
  expect(setAnalyticsUserId).toHaveBeenLastCalledWith('member-1');
  expect(syncNotificationsAfterGate).toHaveBeenCalledTimes(1);
  expect(runLegacyScriptMigrationOnce).toHaveBeenCalledTimes(1);
  expect(flushRecordingUploads).toHaveBeenCalledTimes(1);
  expect(flushCompletionSaves).toHaveBeenCalledTimes(1);
  expect(flushNoteRatings).toHaveBeenCalledTimes(1);
  expect(flushReadingRatings).toHaveBeenCalledTimes(1);
  expect(flushLibraryUploads).toHaveBeenCalledWith('user-1');
});

test('프로필이 덜 찼거나 게스트면 이름을 저장하지 않고 계정 연결도 하지 않는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.me.mockResolvedValue({ id: 'guest-1', account_type: 'guest', profile_complete: false, profile: null });
  await show();

  seen('profile:required:guest-1');
  expect(saveUserName).not.toHaveBeenCalled();
  expect(identifySignupAttributionAccount).toHaveBeenLastCalledWith(null);
  expect(setAnalyticsUserId).toHaveBeenLastCalledWith(null);
  expect(syncNotificationsAfterGate).not.toHaveBeenCalled();
});

test('동의 판정·프로필 읽기가 실패하면 오류 상태로 남는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.consentEntry.mockRejectedValue(new Error('down'));
  apiMock.me.mockRejectedValue(new Error('down'));
  await show();

  seen('consent:error');
  seen('profile:error:-');
});

test('점검이 풀릴 때까지 안내를 들고 있다가, 풀리면 점검 동안 못 읽은 동의·프로필을 다시 읽는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  const down = new ApiError(503, '불안정', 'maintenance');
  apiMock.consentEntry.mockRejectedValue(down);
  apiMock.me.mockRejectedValue(down);
  await show();
  const notice = { message: '옮기는 중', until: '2026-12-02T03:00+09:00' };
  await act(async () => { for (const fn of listeners.maintenance) fn(notice); });
  seen(`maintenance:${JSON.stringify(notice)}`);
  seen('consent:error');

  // 아직 점검이면 그대로 두고 다시 읽지 않는다.
  apiMock.authProviders.mockRejectedValueOnce(down);
  await act(async () => { await auth.recheckMaintenance(); });
  seen(`maintenance:${JSON.stringify(notice)}`);
  expect(apiMock.consentEntry).toHaveBeenCalledTimes(1);

  apiMock.authProviders.mockResolvedValueOnce({ providers: [] });
  apiMock.consentEntry.mockResolvedValue(allowedEntry);
  apiMock.me.mockResolvedValue(completeMe);
  await act(async () => { await auth.recheckMaintenance(); });
  await flush();
  seen('maintenance:-');
  seen('consent:allowed');
  seen('profile:complete:member-1');
});

test('이미 있는 계정으로 로그인하면 토큰을 저장하고 로그인 상태가 된다', async () => {
  (providerAdapter as jest.Mock).mockReturnValue({
    signIn: async () => ({ provider: 'google', idToken: 'id-token', displayName: '구글이름' }),
  });
  apiMock.login.mockResolvedValue({ result: 'signed_in', access_token: 'a', refresh_token: 'r', user: USER });
  await show();

  await act(() => auth.signInWith('google'));
  await flush();

  expect(apiMock.login).toHaveBeenCalledWith({ provider: 'google', id_token: 'id-token' });
  expect(tokens).toMatchObject({ access: 'a', refresh: 'r', user: USER });
  expectAccountReads(1);
  expect(setProviderNameHint).toHaveBeenCalledWith('구글이름');
  expect(lastProviderStore.remember).toHaveBeenCalledWith('google');
  seen('status:signedIn');
  seen('user:user-1');
  seen('consent:allowed');
  seen('profile:complete:member-1');
});

test('토큰 저장이 다른 로그인에 밀리면 로그인 상태로 바꾸지 않는다', async () => {
  tokens.commit = false;
  (providerAdapter as jest.Mock).mockReturnValue({
    signIn: async () => ({ provider: 'kakao', idToken: 'id' }),
  });
  apiMock.login.mockResolvedValue({ result: 'signed_in', access_token: 'a', refresh_token: 'r', user: USER });
  await show();

  await act(() => auth.signInWith('kakao'));

  seen('status:signedOut');
  expect(lastProviderStore.remember).not.toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('login_result', { provider: 'kakao', result: 'superseded', new_identity: false });
});

test('제공자 로그인을 취소하면 서버에 보내지 않는다', async () => {
  (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => null });
  await show();

  await act(() => auth.signInWith('apple'));

  expect(apiMock.login).not.toHaveBeenCalled();
  seen('status:signedOut');
});

test('이메일 겹침 409는 던지지 않고 로그인 안내로 남기며, 지우면 사라진다', async () => {
  (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => ({ provider: 'google', idToken: 'id' }) });
  apiMock.login.mockRejectedValue(
    new ApiError(409, 'conflict', 'account_exists_with_different_provider', undefined, {
      code: 'account_exists_with_different_provider',
      providers: ['kakao', 'naver'],
    }),
  );
  await show();

  await act(() => auth.signInWith('google'));
  seen('notice:{"kind":"email_conflict","provider":"kakao"}');

  await act(async () => auth.clearLoginNotice());
  seen('notice:-');
});

test('겹침이 아닌 로그인 실패는 그대로 던진다', async () => {
  (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => ({ provider: 'google', idToken: 'id' }) });
  apiMock.login.mockRejectedValue(new ApiError(500, 'boom'));
  await show();

  await expect(act(() => auth.signInWith('google'))).rejects.toThrow('boom');
  seen('status:signedOut');
});

describe('처음 온 신원의 가입', () => {
  const documents = [doc('terms', 'terms', true), doc('mkt', 'marketing_email', false)];
  const startSignup = async (expiresIn = 600) => {
    (providerAdapter as jest.Mock).mockReturnValue({
      signIn: async () => ({ provider: 'apple', idToken: 'id', authorizationCode: 'code', displayName: '애플이름' }),
    });
    apiMock.login.mockResolvedValue({
      result: 'signup_required',
      signup_token: 'signup-token',
      expires_in: expiresIn,
      documents,
    });
    await show();
    await act(() => auth.signInWith('apple'));
  };

  test('동의 화면으로 가고, 동의하고 계속하면 계정이 생겨 로그인된다', async () => {
    await startSignup();
    seen('signup:apple/terms,mkt');
    seen('status:signedOut');
    expect(logEvent).toHaveBeenCalledTimes(1);
    expect(logEvent).toHaveBeenCalledWith('login_result', { provider: 'apple', result: 'success', new_identity: true });
    expect(apiMock.login).toHaveBeenCalledWith({ provider: 'apple', id_token: 'id', authorization_code: 'code' });

    apiMock.signup.mockResolvedValue({ access_token: 'a2', refresh_token: 'r2', user: USER });
    let created = false;
    await act(async () => {
      created = await auth.submitSignup(new Map([['terms', 'granted'], ['mkt', 'declined']]));
    });
    await flush();

    expect(created).toBe(true);
    expect(logEvent).toHaveBeenCalledTimes(2);
    expect(logEvent).toHaveBeenLastCalledWith('signup_complete', { provider: 'apple' });
    expect(apiMock.signup).toHaveBeenCalledWith('signup-token', [
      { document_id: 'terms', action: 'granted' },
      { document_id: 'mkt', action: 'declined' },
    ]);
    expect(setProviderNameHint).toHaveBeenLastCalledWith('애플이름');
    expect(lastProviderStore.remember).toHaveBeenCalledWith('apple');
    seen('signup:-');
    seen('status:signedIn');
  });

  test('보는 사이 새 판이 나오면 문서를 다시 받아 바꾼다', async () => {
    await startSignup();
    apiMock.consentDocuments.mockResolvedValue({ documents: [doc('terms-v2', 'terms', true)] });

    await act(() => auth.reloadSignupDocuments());

    seen('signup:apple/terms-v2');
  });

  test('가입 토큰이 만료됐으면 제출하지 않고 로그인 화면으로 돌아간다', async () => {
    await startSignup(0);
    let created = true;
    await act(async () => {
      created = await auth.submitSignup(new Map());
    });

    expect(created).toBe(false);
    expect(apiMock.signup).not.toHaveBeenCalled();
    expect(logEvent).toHaveBeenLastCalledWith('signup_failed', { provider: 'apple', error_code: 'invalid_signup_token' });
    expect(setProviderNameHint).toHaveBeenLastCalledWith(null);
    seen('signup:-');
    seen('notice:-');
  });

  test('제출 중 이메일 겹침이면 안내와 함께 로그인부터 다시 시작한다', async () => {
    await startSignup();
    apiMock.signup.mockRejectedValue(
      new ApiError(409, 'conflict', 'account_exists_with_different_provider', undefined, { providers: ['google'] }),
    );
    let created = true;
    await act(async () => {
      created = await auth.submitSignup(new Map([['terms', 'granted']]));
    });

    expect(created).toBe(false);
    seen('signup:-');
    seen('notice:{"kind":"email_conflict","provider":"google"}');
  });

  test('가입 토큰이 서버에서 거절되면 안내 없이 로그인부터 다시 시작한다', async () => {
    await startSignup();
    apiMock.signup.mockRejectedValue(new ApiError(401, 'bad', 'invalid_signup_token'));
    let created = true;
    await act(async () => {
      created = await auth.submitSignup(new Map([['terms', 'granted']]));
    });

    expect(created).toBe(false);
    seen('signup:-');
    seen('notice:-');
  });

  test('다시 시도할 수 있는 제출 실패는 던지고 동의 화면에 남는다', async () => {
    await startSignup();
    apiMock.signup.mockRejectedValue(new ApiError(500, 'server down'));

    await expect(act(() => auth.submitSignup(new Map([['terms', 'granted']])))).rejects.toThrow('server down');
    seen('signup:apple/terms,mkt');
  });

  test.each([
    [401, 'invalid_signup_token'],
    [409, 'account_exists_with_different_provider'],
    [409, 'consent_document_outdated'],
    [404, 'consent_document_not_found'],
    [422, 'consent_decisions_incomplete'],
    [0, 'network_error'],
  ])('가입 실패 %s/%s는 코드만 한 번 기록하고 완료를 기록하지 않는다', async (status: number, code: string) => {
    await startSignup();
    apiMock.signup.mockRejectedValue(new ApiError(status, 'private response with token', code));
    await act(async () => {
      await auth.submitSignup(new Map([['terms', 'granted']])).catch(() => undefined);
    });
    expect((logEvent as jest.Mock).mock.calls).toEqual([
      ['login_result', { provider: 'apple', result: 'success', new_identity: true }],
      ['signup_failed', { provider: 'apple', error_code: code }],
    ]);
  });

  test('동의 화면에서 나가면 가입 정보를 버리고 받은 안내를 남긴다', async () => {
    await startSignup();
    await act(async () => auth.cancelSignup({ kind: 'notice', message: '안내' }));

    seen('signup:-');
    seen('notice:{"kind":"notice","message":"안내"}');
    expect(setProviderNameHint).toHaveBeenLastCalledWith(null);
  });
});

test('가입 중이 아니면 제출과 문서 다시 받기는 가입 상태를 만들지 않는다', async () => {
  await show();
  apiMock.consentDocuments.mockResolvedValue({ documents: [doc('terms', 'terms', true)] });
  await act(() => auth.reloadSignupDocuments());
  seen('signup:-');

  let created = true;
  await act(async () => {
    created = await auth.submitSignup(new Map());
  });
  expect(created).toBe(false);
  expect(apiMock.signup).not.toHaveBeenCalled();
});

test('로그아웃은 서버 리프레시를 폐기하고 기기 세션을 지운다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'refresh-1', user: USER });
  apiMock.logout.mockRejectedValue(new Error('offline'));
  await show();

  await act(() => auth.signOut());

  expect(detachPushToken).toHaveBeenCalled();
  expect(apiMock.logout).toHaveBeenCalledWith('refresh-1');
  expect(signOutProviders).toHaveBeenCalledTimes(1);
  expect(clearAccountCache).toHaveBeenCalledTimes(1);
  expect(tokens).toMatchObject({ access: null, refresh: null });
  expect(lastProviderStore.forget).not.toHaveBeenCalled();
  expect(identifySignupAttributionAccount).toHaveBeenLastCalledWith(null);
  seen('status:signedOut');
  seen('user:-');
  seen('consent:checking');
  seen('profile:checking:-');
});

test('서버가 세션을 끊어도 로그아웃과 똑같이 이 기기에서 계정을 비운다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  await show();
  expect(currentFirstUseOwner()).toBe('member-1');

  await act(async () => { for (const fn of listeners.cleared) fn(); });

  expect(detachPushToken).toHaveBeenCalledTimes(1);
  expect(cancelReminders).toHaveBeenCalledTimes(1);
  expect(clearAccountCache).toHaveBeenCalledTimes(1);
  expect(identifySignupAttributionAccount).toHaveBeenLastCalledWith(null);
  expect(setAnalyticsUserId).toHaveBeenLastCalledWith(null);
  expect(currentFirstUseOwner()).toBeNull();
  seen('status:signedOut');
});

test('저장된 계정이 다른 계정으로 바뀌면 앞 계정의 것을 비우고 새 계정으로 읽는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  await show();
  apiMock.me.mockResolvedValue({ ...completeMe, id: 'member-2' });

  await act(async () => { for (const fn of listeners.user) fn({ ...USER, id: 'user-2' }); });
  await flush();

  expect(clearAccountCache).toHaveBeenCalledTimes(1);
  expect(setAnalyticsUserId).toHaveBeenCalledWith(null);
  expect(setAnalyticsUserId).toHaveBeenLastCalledWith('member-2');
  expectAccountReads(2);
  expect(currentFirstUseOwner()).toBe('member-2');
});

test('리프레시 토큰이 없으면 서버 로그아웃을 부르지 않는다', async () => {
  await show();
  await act(() => auth.signOut());
  expect(apiMock.logout).not.toHaveBeenCalled();
  seen('status:signedOut');
});

test('탈퇴는 서버 파기 뒤 기기 자료와 마지막 제공자 기억까지 지운다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.deleteMe.mockResolvedValue(undefined);
  await show();

  await act(() => auth.deleteAccount());

  expect(disconnectProviders).toHaveBeenCalledTimes(1);
  expect(apiMock.deleteMe).toHaveBeenCalledTimes(1);
  expect(forgetPushToken).toHaveBeenCalledTimes(1);
  expect(clearLocalAccountData).toHaveBeenCalledTimes(1);
  expect(lastProviderStore.forget).toHaveBeenCalledTimes(1);
  expect(tokens.access).toBeNull();
  expect(setAnalyticsUserId).toHaveBeenLastCalledWith(null);
  seen('status:signedOut');
});

test('탈퇴 요청이 실패하면 기기를 건드리지 않고 로그인 상태로 남는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.deleteMe.mockRejectedValue(new Error('network'));
  await show();

  await expect(act(() => auth.deleteAccount())).rejects.toThrow('network');

  expect(clearLocalAccountData).not.toHaveBeenCalled();
  expect(tokens.access).toBe('a');
  seen('status:signedIn');
});

test('만 14세 미만으로 닫히면 기기를 비우고 회색 상자 안내를 남긴다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  await show();

  await act(() => auth.closeAccountUnder14());

  expect(clearLocalAccountData).toHaveBeenCalledTimes(1);
  expect(lastProviderStore.forget).toHaveBeenCalledTimes(1);
  seen('status:signedOut');
  seen('notice:{"kind":"notice","message":"만 14세 미만은 가입할 수 없어요. 입력한 정보와 계정은 바로 지웠어요."}');
});

test('프로필 저장과 서버가 돌려준 내 계정 반영은 프로필 상태를 바꾼다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.me.mockResolvedValue({ id: 'm', account_type: 'member', profile_complete: false, profile: null });
  await show();
  seen('profile:required:m');

  const saved = { id: 'm', account_type: 'member', profile_complete: true, profile: { name: '하늘' } };
  apiMock.saveProfile.mockResolvedValue(saved);
  let returned: unknown;
  await act(async () => {
    returned = await auth.saveProfile({ name: '하늘' } as never);
  });
  expect(returned).toEqual(saved);
  expect(saveUserName).toHaveBeenCalledWith('하늘');
  seen('profile:complete:m');

  await act(async () => auth.setMe({ id: 'm2', account_type: 'member', profile_complete: true, profile: { name: ' ' } } as never));
  seen('profile:complete:m2');
  expect(saveUserName).toHaveBeenCalledTimes(1);
});

// 11/2 폰 QA — 오프라인으로 켜서 둘 다 못 읽은 뒤 동의 팝업의 다시 시도로 통과해도 프로필 오류 화면이 한 번 더 떴다.
test('프로필도 못 읽은 상태에서 동의를 다시 읽으면 프로필도 다시 읽는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  apiMock.consentEntry.mockRejectedValueOnce(new Error('offline'));
  apiMock.me.mockRejectedValueOnce(new Error('offline'));
  await show();
  seen('consent:error');
  seen('profile:error:-');

  await act(async () => { await auth.refreshConsentEntry(); });
  await flush();
  seen('consent:allowed');
  seen('profile:complete:member-1');
});

test('동의 판정을 다시 읽으면 캐시를 건너뛰고 새 판정을 쓴다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  await show();
  apiMock.consentEntry.mockResolvedValue({ entry_status: 'decision_required', documents: [], pending: [] });

  let entry: unknown;
  await act(async () => {
    entry = await auth.refreshConsentEntry();
  });

  expect(entry).toEqual({ entry_status: 'decision_required', documents: [], pending: [] });
  seen('consent:decision_required');
});

test('늦게 끝난 옛 동의 읽기는 새 결과를 덮지 않는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  let resolveFirst!: (value: unknown) => void;
  apiMock.consentEntry.mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve; }));
  await show();
  seen('consent:checking');

  apiMock.consentEntry.mockResolvedValue({ entry_status: 'decision_required', documents: [], pending: [] });
  await act(async () => { await auth.refreshConsentEntry(); });
  seen('consent:decision_required');

  await act(async () => { resolveFirst(allowedEntry); });
  await flush();
  seen('consent:decision_required');
});

test('늦게 끝난 옛 동의·프로필 실패는 새 상태를 덮지 않는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  let rejectConsent!: (error: unknown) => void;
  let rejectMe!: (error: unknown) => void;
  apiMock.consentEntry.mockImplementationOnce(() => new Promise((_, reject) => { rejectConsent = reject; }));
  apiMock.me.mockImplementationOnce(() => new Promise((_, reject) => { rejectMe = reject; }));
  await show();

  await act(async () => { await auth.refreshConsentEntry(); await auth.reloadProfile(); });
  seen('consent:allowed');
  seen('profile:complete:member-1');

  await act(async () => { rejectConsent(new Error('late')); rejectMe(new Error('late')); });
  await flush();
  seen('consent:allowed');
  seen('profile:complete:member-1');
});

test('늦게 끝난 옛 프로필 읽기는 새 프로필을 덮지 않는다', async () => {
  Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
  let resolveMe!: (value: unknown) => void;
  apiMock.me.mockImplementationOnce(() => new Promise(resolve => { resolveMe = resolve; }));
  await show();

  apiMock.me.mockResolvedValue({ id: 'newer', account_type: 'member', profile_complete: true, profile: null });
  await act(() => auth.reloadProfile());
  seen('profile:complete:newer');

  await act(async () => { resolveMe(completeMe); });
  await flush();
  seen('profile:complete:newer');
});

describe('서버 응답이 보내는 알림', () => {
  beforeEach(async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    await show();
  });

  test('세션이 끊기면 로그아웃 상태로 돌아가고 리마인드를 걷는다', async () => {
    (cancelReminders as jest.Mock).mockClear();
    await act(async () => { for (const fn of listeners.cleared) fn(); });
    seen('status:signedOut');
    seen('consent:checking');
    seen('profile:checking:-');
    expect(cancelReminders).toHaveBeenCalledTimes(1);
  });

  test('동의가 필요하다는 403이면 판정 전체를 다시 읽는다', async () => {
    apiMock.consentEntry.mockResolvedValue({ entry_status: 'decision_required', documents: [], pending: [] });
    await act(async () => { for (const fn of listeners.consent) fn([]); });
    await flush();
    seen('consent:decision_required');
  });

  test('동의 필요로 안 뒤에 한꺼번에 돌아온 403 들은 판정을 다시 읽지 않는다', async () => {
    apiMock.consentEntry.mockResolvedValue({ entry_status: 'decision_required', documents: [], pending: [] });
    await act(async () => { for (const fn of listeners.consent) fn([]); });
    await flush();
    seen('consent:decision_required');
    apiMock.consentEntry.mockClear();
    await act(async () => {
      for (let index = 0; index < 17; index += 1) for (const fn of listeners.consent) fn([]);
    });
    await flush();
    expect(apiMock.consentEntry).not.toHaveBeenCalled();
    seen('consent:decision_required');
  });

  test('프로필이 필요하다는 403이면 프로필을 다시 읽는다', async () => {
    apiMock.me.mockResolvedValue({ id: 'm3', account_type: 'member', profile_complete: false, profile: null });
    await act(async () => { for (const fn of listeners.profile) fn(); });
    await flush();
    seen('profile:required:m3');
  });

  test('426이면 업데이트 안내 상태가 된다', async () => {
    seen('update:false');
    await act(async () => { for (const fn of listeners.update) fn(); });
    seen('update:true');
  });

  test('다른 기기에서 탈퇴했으면 기기를 비우고 로그아웃한다', async () => {
    await act(async () => { for (const fn of listeners.deactivated) fn(); });
    await flush();
    expect(forgetPushToken).toHaveBeenCalledTimes(1);
    expect(clearLocalAccountData).toHaveBeenCalledTimes(1);
    seen('status:signedOut');
  });

  test('저장된 사용자가 교정되면 새 사용자로 다시 읽는다', async () => {
    await act(async () => { for (const fn of listeners.user) fn({ ...USER, id: 'user-2' }); });
    await flush();
    seen('user:user-2');
    seen('status:signedIn');
    expect(apiMock.me).toHaveBeenCalledTimes(2);
  });

  test('앱이 앞으로 돌아오면 게이트 통과 여부를 들고 알림을 다시 맞춘다', async () => {
    await act(async () => { appStateHandler?.('background'); appStateHandler?.('active'); });
    expect(syncNotificationsOnForeground).toHaveBeenCalledTimes(1);
    expect(syncNotificationsOnForeground).toHaveBeenCalledWith(true);
  });

  test('앱이 앞으로 돌아오면 멈춘 영상 올리기를 잇고, 서버에서 지운 영상의 기기 사본을 다시 확인한다', async () => {
    const flushed = (flushLibraryUploads as jest.Mock).mock.calls.length;
    await waitFor(() => expect(forgetRemovedVideos).toHaveBeenCalledTimes(1));
    expect(resumeLibraryUploads).not.toHaveBeenCalled();
    await act(async () => { appStateHandler?.('background'); });
    expect(resumeLibraryUploads).not.toHaveBeenCalled();
    await act(async () => { appStateHandler?.('active'); });
    expect(resumeLibraryUploads).toHaveBeenCalledWith(USER.id);
    await waitFor(() => expect(forgetRemovedVideos).toHaveBeenCalledTimes(2));
    expect(flushLibraryUploads).toHaveBeenCalledTimes(flushed);
  });

  test('요청이 동의 때문에 막히면 그 자리에서 게이트를 닫고, 동의해 allowed 가 되면 연다', async () => {
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    let closedAtOnce = false;
    await act(async () => {
      for (const fn of listeners.consent) fn([]);
      // 막힌 요청이 같은 틱에 기다릴 수 있어야 한다(lib/api-request).
      closedAtOnce = consentGate.isClosed();
    });
    expect(closedAtOnce).toBe(true);
    await flush();
    seen('consent:decision_required');
    seen('blocked:true');

    apiMock.consentEntry.mockResolvedValue(allowedEntry);
    await act(async () => { await auth.refreshConsentEntry(); });
    seen('consent:allowed');
    seen('blocked:false');
    expect(consentGate.isClosed()).toBe(false);
  });

  test('이미 「동의 필요」로 알아 다시 읽지 않는 403 도 게이트를 닫고 막혔다고 알린다', async () => {
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await act(async () => { await auth.refreshConsentEntry(); });
    expect(consentGate.isClosed()).toBe(false);
    seen('blocked:false');
    apiMock.consentEntry.mockClear();

    await act(async () => { for (const fn of listeners.consent) fn([]); });
    await flush();
    expect(apiMock.consentEntry).not.toHaveBeenCalled();
    expect(consentGate.isClosed()).toBe(true);
    seen('blocked:true');
  });

  test('세션이 끊기면 막힘을 풀고 게이트를 연다', async () => {
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await act(async () => { for (const fn of listeners.consent) fn([]); });
    await flush();
    seen('blocked:true');
    await act(async () => { for (const fn of listeners.cleared) fn(); });
    seen('blocked:false');
    expect(consentGate.isClosed()).toBe(false);
  });
});

describe('배경에서 돌아올 때 동의 현황', () => {
  const comeBack = () => act(async () => { appStateHandler?.('background'); appStateHandler?.('active'); });

  test('「동의 필요」로 판정돼도 게이트를 닫지 않는다 — 묻는 동안 서버는 요청을 통과시킨다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await show();
    seen('consent:decision_required');
    expect(consentGate.isClosed()).toBe(false);
  });

  test('다시 읽는 동안 「확인 중」으로 바뀌지 않고, 새 버전을 묻기 시작했으면 그때 바뀐다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    await show();
    let resolveRead!: (value: unknown) => void;
    apiMock.consentEntry.mockImplementationOnce(() => new Promise(resolve => { resolveRead = resolve; }));

    await comeBack();
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(2);
    seen('consent:allowed');

    // 판정이 바뀌었을 때만 문서 본문까지 다시 받는다.
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await act(async () => { resolveRead(decisionRequired); });
    await flush();
    expect(apiMock.consentEntry.mock.calls.slice(1)).toEqual([[{ includeBody: false }], []]);
    seen('consent:decision_required');
    expect(consentGate.isClosed()).toBe(false);
  });

  test('판정이 그대로면 게이트를 지난 뒤의 일을 다시 하지 않는다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    await show();
    await comeBack();
    await flush();
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(2);
    seen('consent:allowed');
    expect(flushRecordingUploads).toHaveBeenCalledTimes(1);
    expect(syncNotificationsAfterGate).toHaveBeenCalledTimes(1);
  });

  test('다른 곳에서 동의를 마쳤으면 allowed 로 바뀌고 게이트를 연다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await show();
    await act(async () => { for (const fn of listeners.consent) fn([]); });
    await flush();
    expect(consentGate.isClosed()).toBe(true);

    apiMock.consentEntry.mockResolvedValue(allowedEntry);
    await comeBack();
    await flush();
    seen('consent:allowed');
    seen('blocked:false');
    expect(consentGate.isClosed()).toBe(false);
  });

  // 재동의 팝업은 entry 가 바뀌면 고른 체크를 지운다. 팝업을 보다 잠깐 나갔다 와도 체크가 남아야 한다.
  test('「동의 필요」가 그대로면 판정 값을 바꾸지 않는다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await show();
    const before = auth.consentEntry;
    apiMock.consentEntry.mockResolvedValue({ ...decisionRequired });
    await comeBack();
    await flush();
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(2);
    expect(auth.consentEntry).toBe(before);
  });

  test('다시 읽기가 실패하면 아무것도 바꾸지 않는다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await show();
    apiMock.consentEntry.mockRejectedValueOnce(new Error('offline'));
    await comeBack();
    await flush();
    seen('consent:decision_required');
  });

  test('다시 읽는 사이 요청이 막혔는데 읽기가 실패하면 보이는 길로 다시 읽어 묻는다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    await show();
    let rejectRead!: (error: unknown) => void;
    apiMock.consentEntry.mockImplementationOnce(() => new Promise((_, reject) => { rejectRead = reject; }));
    await comeBack();
    // 읽는 중이라 403 은 다시 읽기를 부르지 않는다(SOMA-1155).
    await act(async () => { for (const fn of listeners.consent) fn([]); });
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(2);

    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await act(async () => { rejectRead(new Error('offline')); });
    await flush();
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(3);
    seen('consent:decision_required');
    seen('blocked:true');
  });

  test('알림 센터를 내렸다 올린 것(inactive → active)으로는 다시 읽지 않는다', async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    await show();
    await act(async () => { appStateHandler?.('inactive'); appStateHandler?.('active'); });
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(1);
  });

  test('로그아웃 상태이거나 판정을 읽는 중이면 다시 읽지 않는다', async () => {
    await show();
    await comeBack();
    expect(apiMock.consentEntry).not.toHaveBeenCalled();

    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    apiMock.consentEntry.mockImplementation(() => new Promise(() => undefined));
    await act(async () => { for (const fn of listeners.user) fn(USER); });
    seen('consent:checking');
    await comeBack();
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(1);
  });
});

describe('지난번에 동의와 프로필 확인을 통과한 사람', () => {
  const passed = { ...completeMe, id: USER.id };
  const DAY = 24 * 60 * 60 * 1000;
  /** 앱을 켠다. 동의 판정과 내 정보의 답은 시험이 돌려준다. Error 를 주면 읽지 못한 것이다. */
  const openApp = async () => {
    Object.assign(tokens, { access: 'a', refresh: 'r', user: USER });
    let answerEntry!: (value: unknown) => void;
    let answerMe!: (value: unknown) => void;
    const orThrow = (value: unknown) => { if (value instanceof Error) throw value; return value; };
    apiMock.consentEntry.mockImplementationOnce(() => new Promise(resolve => { answerEntry = resolve; }).then(orThrow));
    apiMock.me.mockImplementationOnce(() => new Promise(resolve => { answerMe = resolve; }).then(orThrow));
    await show();
    return async (entry: unknown, me: unknown) => {
      await act(async () => { answerEntry(entry); answerMe(me); });
      await flush();
    };
  };

  test('확인하는 답을 기다리지 않고 홈을 열고, 답이 같으면 확인했다고만 적는다', async () => {
    await rememberPassedGate(passed as never);
    const answer = await openApp();
    seen('status:signedIn');
    seen('consent:allowed');
    seen(`profile:complete:${USER.id}`);
    // 문서 본문은 물을 것이 생겼을 때만 받는다.
    expect(apiMock.consentEntry.mock.calls).toEqual([[{ includeBody: false }]]);
    expect(auth.consentEntry.entry).toBeNull();
    const shown = auth.profile;
    await answer(allowedEntry, { ...passed });
    expect(auth.consentEntry).toEqual({ status: 'allowed', entry: allowedEntry, error: null });
    expect(auth.profile).toBe(shown);
    expect(apiMock.consentEntry).toHaveBeenCalledTimes(1);
    expect(syncNotificationsAfterGate).toHaveBeenCalledTimes(1);
  });

  test('확인하지 못했으면 확인되지 않은 채로 두고 지난번 날짜도 늘리지 않는다. 앱으로 돌아왔을 때 확인되면 그때 적는다', async () => {
    await rememberPassedGate(passed as never, Date.now() - 6 * DAY);
    const answer = await openApp();
    await answer(new Error('offline'), new Error('offline'));
    seen('consent:allowed');
    expect(auth.consentEntry.entry).toBeNull();
    expect(await readPassedGate(Date.now() + 2 * DAY)).toBeNull();

    await act(async () => { appStateHandler?.('background'); appStateHandler?.('active'); });
    await flush();
    expect(auth.consentEntry.entry).toEqual(allowedEntry);
    expect(await readPassedGate(Date.now() + 2 * DAY)).toEqual(passed);
  });

  test('그사이 물을 동의가 생겼으면 문서까지 받아 묻고, 다음에는 홈부터 열지 않는다', async () => {
    await rememberPassedGate(passed as never);
    const answer = await openApp();
    apiMock.consentEntry.mockResolvedValue(decisionRequired);
    await answer(decisionRequired, passed);
    seen('consent:decision_required');
    expect(auth.consentEntry.entry).toBe(decisionRequired);
    expect(await readPassedGate()).toBeNull();
  });

  test('그사이 프로필을 다시 채워야 하게 됐으면 프로필 화면으로 가고, 다음에는 홈부터 열지 않는다', async () => {
    await rememberPassedGate(passed as never);
    const answer = await openApp();
    await answer(allowedEntry, { ...passed, profile_complete: false });
    seen(`profile:required:${USER.id}`);
    expect(await readPassedGate()).toBeNull();
  });

  test('그사이 프로필이 바뀌었으면 새 프로필로 바꾸고 그것을 남긴다', async () => {
    await rememberPassedGate(passed as never);
    const answer = await openApp();
    const renamed = { ...passed, profile: { name: '서준' } };
    await answer(allowedEntry, renamed);
    expect(auth.profile.me).toEqual(renamed);
    expect(await readPassedGate()).toEqual(renamed);
  });

  test.each([
    ['다른 사람이 통과한 것', completeMe, 0],
    ['7일이 지난 것', passed, 7 * DAY],
  ])('%s으로는 열지 않고 확인부터 한다', async (_, me, age) => {
    await rememberPassedGate(me as never, Date.now() - age);
    const answer = await openApp();
    seen('consent:checking');
    seen('profile:checking:-');
    await answer(allowedEntry, passed);
    seen('consent:allowed');
    expect(await readPassedGate()).toEqual(passed);
  });
});

test('화면이 내려간 뒤 끝난 토큰 읽기는 상태를 바꾸지 않는다', async () => {
  let resolveLoad!: (value: boolean) => void;
  const tokenStore = jest.requireMock('@/lib/token-store');
  tokenStore.loadTokens.mockImplementationOnce(() => new Promise(resolve => { resolveLoad = resolve; }));
  const view = await render(
    <AuthProvider>
      <Probe />
    </AuthProvider>,
  );
  seen('status:loading');
  await view.unmount();
  await act(async () => { resolveLoad(false); });
  expect(cancelReminders).not.toHaveBeenCalled();
  expect(listeners.cleared.size).toBe(0);
});

test('AuthProvider 밖에서 useAuth를 부르면 알려 준다', async () => {
  jest.spyOn(console, 'error').mockImplementation(() => undefined);
  await expect(render(<Probe />)).rejects.toThrow('useAuth must be used within AuthProvider');
});

describe('로그인 결과 계측', () => {
  test.each(['google', 'apple', 'kakao', 'naver'] as const)('%s 성공은 신원·토큰 없이 한 번 기록한다', async (provider: LoginProvider) => {
    (providerAdapter as jest.Mock).mockReturnValue({
      signIn: async () => ({
        provider,
        idToken: 'private-token',
        displayName: 'private-name',
        authorizationCode: 'private-code',
        codeVerifier: 'private-verifier',
        redirectUri: 'https://example.com/callback',
      }),
    });
    apiMock.login.mockResolvedValue({ result: 'signed_in', access_token: 'a', refresh_token: 'r', user: USER });
    await show();
    await act(() => auth.signInWith(provider));
    expect((logEvent as jest.Mock).mock.calls).toEqual([
      ['login_result', { provider, result: 'success', new_identity: false }],
    ]);
  });

  test.each(['google', 'apple', 'kakao', 'naver'] as const)('%s 취소는 실패와 구분한다', async (provider: LoginProvider) => {
    (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => null });
    await show();
    await act(() => auth.signInWith(provider));
    expect((logEvent as jest.Mock).mock.calls).toEqual([
      ['login_result', { provider, result: 'cancel' }],
    ]);
    expect(apiMock.login).not.toHaveBeenCalled();
  });

  test.each([
    [new ApiError(409, 'private email', 'account_exists_with_different_provider'), 'account_exists_with_different_provider'],
    [new ApiError(401, 'private token', 'invalid_provider_token'), 'invalid_provider_token'],
    [new ApiError(500, 'private body'), 'http_500'],
    [new ApiError(0, 'private url', 'network_error'), 'network_error'],
    [new ApiError(0, 'private timeout', 'timeout'), 'timeout'],
  ])('서버 로그인 실패는 알려진 코드나 HTTP 상태만 기록한다', async (error: ApiError, code: string) => {
    (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => ({ provider: 'google', idToken: 'id' }) });
    apiMock.login.mockRejectedValue(error);
    await show();
    await act(async () => { await auth.signInWith('google').catch(() => undefined); });
    expect((logEvent as jest.Mock).mock.calls).toEqual([
      ['login_result', { provider: 'google', result: 'failure', error_code: code }],
    ]);
  });

  test.each([
    ['NETWORK_ERROR', 'NETWORK_ERROR'],
    ['private_token_123', 'unknown_error'],
    ['person@example.com', 'unknown_error'],
    [undefined, 'unknown_error'],
  ])('SDK 실패의 미등록 코드·메시지는 보내지 않는다: %s', async (code: string | undefined, expected: string) => {
    const error = Object.assign(new Error('private message'), { code });
    (providerAdapter as jest.Mock).mockReturnValue({ signIn: async () => { throw error; } });
    await show();
    await expect(act(() => auth.signInWith('google'))).rejects.toThrow(error);
    expect((logEvent as jest.Mock).mock.calls).toEqual([
      ['login_result', { provider: 'google', result: 'failure', error_code: expected }],
    ]);
    expect(apiMock.login).not.toHaveBeenCalled();
  });
});
