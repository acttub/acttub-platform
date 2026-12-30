import AsyncStorage from '@react-native-async-storage/async-storage';
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { AppState } from 'react-native';

import {
  api,
  type AuthUser,
  type ConsentEntryResponse,
  type MeResponse,
  type TokenPair,
} from '@/lib/api';
import { useLatestRef } from '@/hooks/use-latest-ref';
import { ApiError, type MaintenanceNotice } from '@/lib/api-request';
import type { ProfileGateStatus } from '@/lib/app-bootstrap';
import { forgetPassedGate, readPassedGate, rememberPassedGate } from '@/lib/passed-gate';
import { runLegacyScriptMigrationOnce } from '@/lib/reading/legacy-migration-runner';
import { flushNoteRatings } from '@/lib/note-rating';
import { flushReadingRatings } from '@/lib/reading-rating';
import { flushLibraryUploads, forgetRemovedVideos, resumeLibraryUploads } from '@/lib/library/library-runner';
import { keepOldPurgePromises } from '@/lib/practice/old-purge-promises';
import { flushCompletionSaves } from '@/lib/reading/completion-saves';
import { flushRecordingUploads } from '@/lib/reading/recording-runner';
import {
  signOutBestEffort,
  wipeClosedAccount,
  withdrawAccount,
  type ClosedAccountDependencies,
} from '@/lib/auth-session';
import { rememberSkeletonHints } from '@/lib/skeleton-hint';
import { createConsentEntrySession } from '@/lib/consent-entry';
import { consentGate } from '@/lib/consent-gate';
import {
  buildSignupDecisions,
  signupFailureAction,
  type ConsentChoice,
} from '@/lib/consent-entry-submission';
import { lastProviderStore } from '@/lib/last-provider';
import { afterHomeReady } from '@/lib/launch-splash';
import { clearAccountCache, clearLocalAccountData } from '@/lib/local-account-data';
import {
  emailConflictNotice,
  isSignupExpired,
  loginRequestBody,
  resolveLoginOutcome,
  type LoginNotice,
  type LoginProvider,
  type PendingSignup,
} from '@/lib/login-flow';
import {
  cancelReminders,
  detachPushToken,
  forgetPushToken,
  syncNotificationsAfterGate,
  syncNotificationsOnForeground,
} from '@/lib/notifications';
import { saveUserName, setProviderNameHint } from '@/lib/profile';
import {
  profileGateStatus,
  type ProfilePayload,
} from '@/lib/profile-form';
import { disconnectProviders, providerAdapter, signOutProviders } from '@/lib/provider-sdk';
import { identifySignupAttributionAccount } from '@/lib/signup-attribution-runtime';
import { logEvent, setAnalyticsUserId } from '@/lib/analytics';
import { setFirstUseOwner } from '@/lib/practice/first-use-graduation';
import { translate as t } from '@/lib/i18n';
import { maintenanceLifted } from '@/lib/maintenance';
import {
  clearTokens,
  getRefreshToken,
  getStoredUser,
  loadTokens,
  onAccountDeactivated,
  onConsentRequired,
  onMaintenance,
  onProfileRequired,
  onStoredUserChanged,
  onTokensCleared,
  onUpdateRequired,
  setTokens,
} from '@/lib/token-store';

/**
 * 인증 상태 컨텍스트.
 * - 앱 시작 시 저장된 토큰을 로드해 로그인 여부를 판단(status).
 * - 제공자가 준 자격 값을 v2 /auth/login과 교환하고 응답의 result로 가른다. 이미 있는 계정은
 *   토큰을 받고, 처음 온 신원은 가입 토큰과 동의 문서를 들고 동의 화면으로 간다(signup).
 *   계정은 가입 제출이 통과한 순간 생긴다. 동의 화면에서 나가면 아무것도 남지 않는다.
 * - 새 로그인과 저장 세션 복원 모두 동의 진입 판정과 프로필 완성 여부를 서버에서 읽는다.
 *   게이트 순서는 인증 → 동의 → 프로필 → 탭이다(app-bootstrap).
 * - refresh 실패/로그아웃으로 토큰이 비워지면(onTokensCleared) 자동으로 signedOut.
 */

type AuthStatus = 'loading' | 'signedIn' | 'signedOut';

// 인증 오류 본문·메시지에는 신원이나 자격 값이 섞일 수 있다. 알려진 코드만 계측에 보낸다.
const AUTH_ERROR_CODES = new Set([
  'unsupported_provider', 'invalid_provider_token', 'account_exists_with_different_provider',
  'authorization_code_required', 'provider_unavailable', 'provider_not_configured',
  'invalid_signup_token', 'consent_document_not_found', 'consent_document_outdated',
  'consent_decisions_incomplete', 'required_consent_cannot_be_declined', 'age_confirmation_required',
  'network_error', 'timeout', 'cancelled', 'validation_failed', 'rate_limited', 'maintenance',
  'IN_PROGRESS', 'PLAY_SERVICES_NOT_AVAILABLE', 'NETWORK_ERROR', 'DEVELOPER_ERROR',
  'ERR_REQUEST_FAILED', 'ERR_REQUEST_NOT_HANDLED', 'ERR_REQUEST_UNKNOWN',
  '7', '10', '12500',
]);

function authErrorCode(error: unknown): string {
  const code = typeof error === 'object' && error !== null && 'code' in error ? error.code : undefined;
  if ((typeof code === 'string' || typeof code === 'number') && AUTH_ERROR_CODES.has(String(code))) {
    return String(code);
  }
  if (error instanceof ApiError && Number.isInteger(error.status) && error.status >= 400 && error.status <= 599) {
    return `http_${error.status}`;
  }
  return 'unknown_error';
}

export type ConsentEntryState =
  | { status: 'checking'; entry: null; error: null }
  | { status: 'error'; entry: null; error: unknown }
  /** 지난번에 통과한 것으로 먼저 연 동안에는 entry 가 비어 있고, 서버가 확인하면 채운다(lib/passed-gate). */
  | { status: 'allowed'; entry: ConsentEntryResponse | null; error: null }
  | { status: 'decision_required'; entry: ConsentEntryResponse; error: null };

/** 서버에서 읽은 내 계정과 프로필. status가 프로필 게이트를 정한다. */
export type ProfileState = {
  status: ProfileGateStatus;
  me: MeResponse | null;
  error: unknown;
};

type AuthContextValue = {
  status: AuthStatus;
  user: AuthUser | null;
  consentEntry: ConsentEntryState;
  /**
   * 요청이 403 consent_required 로 실제로 막혔다. 막힌 요청은 동의를 기다리므로 재동의 팝업을 홈이 아니어도 그 자리에서
   * 띄운다(app/_layout). 판정이 allowed 가 되거나 세션이 바뀌면 풀린다.
   */
  consentBlocked: boolean;
  profile: ProfileState;
  /** 처음 온 신원이 동의 화면에서 들고 있는 가입 토큰과 문서. 계정은 아직 없다. */
  signup: PendingSignup | null;
  /** 서버가 426으로 답했다. 업데이트 안내 화면만 보여 준다. */
  updateRequired: boolean;
  /** 점검 Worker 가 503 maintenance 로 답했다. 풀릴 때까지 점검 화면만 보여 준다(app/maintenance). */
  maintenance: MaintenanceNotice | null;
  /** 점검이 풀렸는지 서버에 묻는다. 풀렸으면 maintenance 를 비우고 점검 동안 못 읽은 동의·프로필을 다시 읽는다. */
  recheckMaintenance: () => Promise<void>;
  /** 로그인 화면에 띄울 안내. 이메일 겹침 팝업과 만 14세 미만으로 닫힌 계정의 회색 상자. */
  loginNotice: LoginNotice | null;
  clearLoginNotice: () => void;
  /** 이메일 겹침 409는 던지지 않고 loginNotice로 남긴다. 다른 실패는 던진다. */
  signInWith: (provider: LoginProvider) => Promise<void>;
  /**
   * 동의 화면의 "동의하고 계속하기". 통과하면 그 순간 계정이 생기고 로그인된다.
   * 가입 토큰 만료와 이메일 겹침은 던지지 않고 로그인 화면으로 돌려보낸다.
   */
  /** 계정이 만들어졌으면 true. 가입 토큰 만료·이메일 겹침으로 로그인부터 다시 시작하면 false. */
  submitSignup: (choices: ReadonlyMap<string, ConsentChoice>) => Promise<boolean>;
  /** 보는 사이 새 판이 나왔을 때 가입 화면의 문서를 다시 받는다. */
  reloadSignupDocuments: () => Promise<void>;
  /** 가입 중의 동의 화면에서 나간다. 가입 토큰과 제공자가 준 이름을 버린다. */
  cancelSignup: (notice?: LoginNotice) => void;
  signOut: () => Promise<void>;
  /**
   * 회원탈퇴. 서버에 파기를 요청하고, 성공하면 이 기기에 남은 것까지 지운다.
   * 되돌릴 수 없다 — 부르기 전에 반드시 확인을 받는다.
   */
  deleteAccount: () => Promise<void>;
  refreshConsentEntry: () => Promise<ConsentEntryResponse>;
  reloadProfile: () => Promise<void>;
  /** 프로필 여섯 항목을 저장한다. 가입 게이트에서는 저장이 곧 게이트 통과다. */
  saveProfile: (payload: ProfilePayload) => Promise<MeResponse>;
  /** 서버가 돌려준 내 계정(사진 올리기·지우기의 응답)을 그대로 반영한다. */
  setMe: (me: MeResponse) => void;
  /** 가입 게이트에서 만 14세 미만이라 서버가 계정을 닫았다. 기기를 비우고 로그인으로 보낸다. */
  closeAccountUnder14: () => Promise<void>;
};

const AuthContext = createContext<AuthContextValue | null>(null);

const PROFILE_CHECKING: ProfileState = { status: 'checking', me: null, error: null };

/**
 * 계정이 서버에서 사라진 뒤 이 기기를 비우는 한 벌(auth-session 의 wipeClosedAccount 가 순서를 정한다).
 * 탈퇴, 다른 기기에서 한 탈퇴, 가입 게이트의 만 14세 미만 닫힘이 같이 쓴다.
 */
const CLOSED_ACCOUNT_STEPS: ClosedAccountDependencies = {
  // 서버의 push_tokens 는 서버가 전부 지웠다. 기기의 기록과 알람만 걷는다.
  forgetPushToken,
  cancelReminders,
  wipeLocalData: clearLocalAccountData,
  // 마지막 로그인 제공자 기억은 로그아웃에는 남기지만, 계정이 사라질 때는 지운다.
  forgetLastProvider: () => lastProviderStore.forget(),
  providerLogout: signOutProviders,
  // 서버 로그아웃은 부르지 않는다 — refresh 는 서버가 이미 전부 끊었다.
  clearLocalSession: clearTokens,
};

/**
 * 이 기기에서 계정의 흔적을 비운다. 로그아웃, 탈퇴, 서버가 세션을 끊었을 때, 저장된 계정이 다른 계정으로 바뀌었을 때가
 * 모두 여기를 지난다 — 한 길만 빠져도 다음 사람에게 앞사람의 것이 보인다.
 */
function forgetAccount(): void {
  identifySignupAttributionAccount(null);
  void setAnalyticsUserId(null);
  setFirstUseOwner(null);
  void clearAccountCache().catch(() => undefined);
}

/** 옛 앱이 약속한 파기를 지킨 뒤, 서버에서 지운 영상의 기기 사본을 지운다. 못 하면 다음에 앱을 열 때 다시 한다. */
const removeOldVideos = () => keepOldPurgePromises().catch(() => undefined).then(forgetRemovedVideos);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<AuthStatus>('loading');
  const [user, setUser] = useState<AuthUser | null>(null);
  const [consentEntry, setConsentEntry] = useState<ConsentEntryState>({
    status: 'checking',
    entry: null,
    error: null,
  });
  const [consentBlocked, setConsentBlocked] = useState(false);
  const [profile, setProfile] = useState<ProfileState>(PROFILE_CHECKING);
  const [signup, setSignup] = useState<PendingSignup | null>(null);
  const [updateRequired, setUpdateRequired] = useState(false);
  const [maintenance, setMaintenance] = useState<MaintenanceNotice | null>(null);
  const [loginNotice, setLoginNotice] = useState<LoginNotice | null>(null);
  const [consentEntrySession] = useState(() =>
    createConsentEntrySession({
      readEntry: (options) => api.consentEntry(options),
    }),
  );
  const consentLoadGeneration = useRef(0);
  const profileLoadGeneration = useRef(0);

  /** 붙잡은 요청을 보내고 「막혔다」를 푼다. 둘은 언제나 함께 바뀐다. */
  const openConsentGate = useCallback(() => {
    consentGate.open();
    setConsentBlocked(false);
  }, []);

  const loadConsentEntry = useCallback(
    async ({ refresh = false }: { refresh?: boolean } = {}): Promise<ConsentEntryResponse> => {
      const generation = ++consentLoadGeneration.current;
      setConsentEntry({ status: 'checking', entry: null, error: null });
      try {
        let entry: ConsentEntryResponse;
        if (refresh) entry = await consentEntrySession.refresh();
        else entry = await consentEntrySession.readOnce();
        if (generation === consentLoadGeneration.current) {
          // allowed 가 되는 순간 붙잡은 요청을 바로 보낸다(SOMA-1155). '동의 필요'라고 닫지는 않는다 — 묻기 시작부터 막기
          // 시작까지는 서버가 요청을 통과시킨다. 닫는 것은 팝업이 떠 있을 때(app/_layout)와 요청이 막혔을 때다(SOMA-1194).
          if (entry.entry_status === 'allowed') openConsentGate();
          setConsentEntry({
            status: entry.entry_status,
            entry,
            error: null,
          });
        }
        return entry;
      } catch (error) {
        if (generation === consentLoadGeneration.current) {
          setConsentEntry({ status: 'error', entry: null, error });
        }
        throw error;
      }
    },
    [consentEntrySession, openConsentGate],
  );

  const resetConsentEntry = useCallback(() => {
    consentLoadGeneration.current += 1;
    consentEntrySession.clear();
    // 붙잡혀 있던 요청은 세션이 바뀌었으므로 풀려나자마자 session_changed 로 끝난다.
    openConsentGate();
    setConsentEntry({ status: 'checking', entry: null, error: null });
  }, [consentEntrySession, openConsentGate]);

  const applyMe = useCallback((me: MeResponse) => {
    profileLoadGeneration.current += 1;
    setProfile({ status: profileGateStatus(me), me, error: null });
    // 홈 인사말과 프로필 탭이 읽는 기기 캐시. 정본은 서버의 profile.name이다.
    const name = me.profile?.name?.trim();
    if (me.profile_complete && name) void saveUserName(name).catch(() => undefined);
    // 가입을 마친 회원만 Airbridge 계정으로 잇고, 보내지 못한 유입 광고가 있으면 보낸다(SOMA-588).
    // 같은 내부 번호를 GA 사용자 ID로도 붙여 화면·동작 기록을 계정과 잇는다.
    const memberId = me.account_type === 'member' && me.profile_complete ? me.id : null;
    identifySignupAttributionAccount(memberId);
    void setAnalyticsUserId(memberId);
    // 첫 사용자 졸업 표시는 게스트도 계정별로 남긴다(SOMA-827).
    setFirstUseOwner(me.id);
  }, []);

  const reloadProfile = useCallback(async () => {
    const generation = ++profileLoadGeneration.current;
    setProfile(PROFILE_CHECKING);
    try {
      const me = await api.me();
      if (generation === profileLoadGeneration.current) applyMe(me);
    } catch (error) {
      if (generation === profileLoadGeneration.current) {
        setProfile({ status: 'error', me: null, error });
      }
    }
  }, [applyMe]);

  // 오프라인으로 앱을 켜면 동의와 프로필을 둘 다 못 읽는다. 동의 팝업에서 다시 시도해 통과하면 프로필도 함께
  // 다시 읽는다 — 전에는 「프로필을 불러오지 못했어요」에서 한 번 더 눌러야 했다(11/2 폰 QA).
  const profileStatusRef = useLatestRef(profile.status);
  const refreshConsentEntry = useCallback(async () => {
    const entry = await loadConsentEntry({ refresh: true });
    if (profileStatusRef.current === 'error') void reloadProfile();
    return entry;
  }, [loadConsentEntry, profileStatusRef, reloadProfile]);

  const resetProfile = useCallback(() => {
    profileLoadGeneration.current += 1;
    setProfile(PROFILE_CHECKING);
  }, []);

  // 동의 현황을 조용히 다시 읽는다 — 지난번에 통과한 것으로 홈을 먼저 연 뒤와 배경에서 돌아왔을 때. 앱을 켜 둔 채 새 버전을 묻기
  // 시작한 시각을 넘긴 회원에게도 묻는다(SOMA-1194). 본문(약 70KB)은 판정이 바뀌었을 때만 받는다. 'checking' 을 거치지 않고 판정이
  // 바뀔 때만 반영한다. 거치면 게이트 세대·복구(app/_layout)와 게이트 통과 효과(알림 동기화·업로드 비우기 등)가 돌아올 때마다 다시
  // 돈다. 실패하면 아무것도 바꾸지 않는다. 다만 그사이 요청이 막혀 게이트가 닫혔는데 allowed 로 알아 팝업도 없으면 붙잡힌 요청이 풀릴
  // 길이 없으니, 보이는 길로 다시 읽어 팝업을 띄운다.
  const consentStatusRef = useLatestRef(consentEntry.status);
  const recheckConsentEntryQuietly = useCallback(async () => {
    const generation = consentLoadGeneration.current;
    try {
      const now = await consentEntrySession.recheck();
      if (generation !== consentLoadGeneration.current) return;
      if (now.entry_status === 'allowed') openConsentGate();
      if (now.entry_status === consentStatusRef.current) {
        setConsentEntry((known) => (known.status === 'allowed' && !known.entry ? { ...known, entry: now } : known));
        return;
      }
      const entry = await consentEntrySession.refresh();
      if (generation !== consentLoadGeneration.current) return;
      setConsentEntry({ status: entry.entry_status, entry, error: null });
    } catch {
      if (
        generation === consentLoadGeneration.current &&
        consentGate.isClosed() &&
        consentStatusRef.current === 'allowed'
      ) {
        void loadConsentEntry({ refresh: true }).catch(() => undefined);
      }
    }
  }, [consentEntrySession, consentStatusRef, loadConsentEntry, openConsentGate]);

  /** 홈을 먼저 그린 뒤 내 정보를 확인한다. 같으면 아무것도 바꾸지 않는다. */
  const recheckMeQuietly = useCallback(async (shown: MeResponse) => {
    const generation = profileLoadGeneration.current;
    const me = await api.me().catch(() => null);
    if (me && generation === profileLoadGeneration.current && JSON.stringify(me) !== JSON.stringify(shown)) applyMe(me);
  }, [applyMe]);

  useEffect(() => {
    let active = true;
    void Promise.all([loadTokens(), readPassedGate()]).then(([hasToken, passed]) => {
      if (!active) return;
      if (!hasToken) {
        // 로그아웃한 폰에는 리마인드 알람이 없어야 한다. 옛 빌드가 로그인 없이 맞춰 둔 것도 걷는다.
        void cancelReminders().catch(() => undefined);
        setUser(null);
        setStatus('signedOut');
        return;
      }
      const stored = getStoredUser();
      setUser(stored);
      setStatus('signedIn');
      if (passed && passed.id === stored?.id) {
        // 지난번에 통과한 사람은 홈부터 그리고, 확인은 뒤에서 한다(lib/passed-gate).
        openConsentGate();
        setConsentEntry({ status: 'allowed', entry: null, error: null });
        applyMe(passed);
        void recheckConsentEntryQuietly();
        void recheckMeQuietly(passed);
        return;
      }
      // 갱신 응답에는 동의 목록이 없으므로 앱을 열 때 미결정 동의와 프로필을 직접 읽는다.
      void loadConsentEntry().catch(() => undefined);
      void reloadProfile();
    });
    const unsubTokens = onTokensCleared(() => {
      // 로그아웃과 탈퇴도 여기로 온다. 서버가 세션을 끊어 나가는 폰에도 푸시 토큰과 리마인드 알람이 없어야 한다.
      void detachPushToken().catch(() => undefined);
      void cancelReminders().catch(() => undefined);
      forgetAccount();
      resetConsentEntry();
      resetProfile();
      setUser(null);
      setStatus('signedOut');
    });
    // 막힌 요청은 동의를 기다렸다 한 번 다시 간다(lib/api-request). 같은 틱에 기다릴 수 있게 게이트를 먼저 닫는다(SOMA-1194).
    // 403 에 실린 미결정 목록은 요약이다. 화면은 판정 전체(entry)를 다시 읽어 그린다. 이미 읽는 중이거나 '동의 필요'로
    // 알고 있으면 다시 읽지 않는다 — 한꺼번에 막힌 요청마다 판정을 다시 읽어 한 실행에 다섯 번씩 나갔다(SOMA-1155).
    const unsubConsent = onConsentRequired(() => {
      consentGate.close();
      setConsentBlocked(true);
      if (!consentEntrySession.shouldRecheckOnRejection()) return;
      void loadConsentEntry({ refresh: true }).catch(() => undefined);
    });
    const unsubProfile = onProfileRequired(() => {
      // 이미 「프로필 필요」로 알고 있으면(이름 화면에 있는 중) 다시 읽지 않는다 — 다시 읽는 동안 이름 화면이 로딩으로 바뀐다(11/2 폰 QA).
      if (profileStatusRef.current === 'required') return;
      void reloadProfile();
    });
    const unsubUpdate = onUpdateRequired(() => setUpdateRequired(true));
    const unsubMaintenance = onMaintenance(setMaintenance);
    // 다른 기기에서 탈퇴했거나, 탈퇴 후 액세스 토큰이 아직 만료되지 않은 경우.
    // refresh 로 풀 수 없으므로 세션을 끊는다.
    const unsubDeactivated = onAccountDeactivated(() => {
      void wipeClosedAccount(CLOSED_ACCOUNT_STEPS);
    });
    const unsubStoredUser = onStoredUserChanged((nextUser) => {
      forgetAccount();
      resetConsentEntry();
      setUser(nextUser);
      setStatus('signedIn');
      void loadConsentEntry().catch(() => undefined);
      void reloadProfile();
    });
    return () => {
      active = false;
      consentLoadGeneration.current += 1;
      profileLoadGeneration.current += 1;
      unsubTokens();
      unsubConsent();
      unsubProfile();
      unsubUpdate();
      unsubMaintenance();
      unsubDeactivated();
      unsubStoredUser();
    };
  }, [applyMe, loadConsentEntry, openConsentGate, profileStatusRef, recheckConsentEntryQuietly, recheckMeQuietly, reloadProfile, resetConsentEntry, resetProfile]);

  // 푸시 토큰 등록은 보호 기능이다. 동의와 프로필이 끝난 뒤에만 서버가 받으므로, 게이트를
  // 통과한 순간과 (게이트가 이미 끝난 회원은) 앱을 열 때 등록한다. 서버의 알림 토글을 읽어
  // 옛 판이 남긴 로컬 리마인드도 취소한다. 최선 노력이라 기다리지 않는다.
  const gatePassed =
    status === 'signedIn' && consentEntry.status === 'allowed' && profile.status === 'complete';
  useEffect(() => {
    // 앱을 켤 때는 홈 첫 화면에 필요한 기록을 다 받은 뒤에 맞춘다(lib/launch-splash afterHomeReady).
    if (gatePassed) void syncNotificationsAfterGate(afterHomeReady()).catch(() => undefined);
  }, [gatePassed, user?.id]);
  // 다음에 켤 때 홈부터 열 사람(lib/passed-gate). 서버가 동의를 확인한 뒤에만 적고, 물을 것이 생기면 지운다.
  const passedMe = gatePassed && consentEntry.entry ? profile.me : null;
  const hasToAsk = consentEntry.status === 'decision_required' || profile.status === 'required';
  useEffect(() => {
    if (passedMe) void rememberPassedGate(passedMe).catch(() => undefined);
    else if (hasToAsk) void forgetPassedGate().catch(() => undefined);
  }, [passedMe, hasToAsk]);

  // 0.1.0 이전 앱이 기기에 남긴 대본은 게이트를 지난 뒤 한 번 서버로 옮긴다(reading.script). 보호 기능이라
  // 그 전에는 서버가 받지 않는다. 실패한 대본은 기기에 남아 다음 실행에 다시 한다. 기다리지 않는다.
  useEffect(() => {
    if (gatePassed) void runLegacyScriptMigrationOnce();
  }, [gatePassed]);

  // 올리지 못한 줄 단위 녹음과 완료 저장은 앱을 다시 열어도 기기에 남는다 — 게이트를 지나면 이어서 보낸다(reading.recording·session).
  useEffect(() => {
    if (!gatePassed) return;
    void flushRecordingUploads().catch(() => undefined);
    void flushCompletionSaves().catch(() => undefined);
  }, [gatePassed]);

  // 없앤 이탈 설문이 못 보내고 기기에 남긴 답을 지운다. 연락처가 들어 있을 수 있다.
  useEffect(() => {
    void AsyncStorage.removeItem('acttub.feedback.pending').catch(() => undefined);
  }, []);

  // 못 보낸 노트·리딩 평가도 같은 요청 id 로 다시 보낸다(practice.note·reading.session) — 노트·회차마다 마지막 평가 하나다.
  useEffect(() => {
    if (gatePassed) {
      void flushNoteRatings();
      void flushReadingRatings();
    }
  }, [gatePassed]);

  // 보관함 영상(practice.record) — 게이트를 지나면 밀린 것을 모두 이어 올리고, 서버에서 지운 영상의 기기 사본을 지운다.
  // 앱으로 돌아왔을 때도 아래 AppState 구독이 다시 한다.
  const videoOwner = gatePassed ? (user?.id ?? null) : null;
  useEffect(() => {
    if (!videoOwner) return;
    void flushLibraryUploads(videoOwner);
    void removeOldVideos();
  }, [videoOwner]);

  // 점검 동안 동의·프로필 읽기가 실패해 있다. 풀린 뒤 그대로 두면 홈에 「불러오지 못했어요」가 뜬다.
  const recheckMaintenance = useCallback(async () => {
    if (!(await maintenanceLifted(() => api.authProviders()))) return;
    setMaintenance(null);
    if (consentStatusRef.current === 'error') void refreshConsentEntry().catch(() => undefined);
    else if (profileStatusRef.current === 'error') void reloadProfile();
  }, [consentStatusRef, profileStatusRef, refreshConsentEntry, reloadProfile]);

  // "앱을 열 때"는 새로 켤 때만이 아니다. 배경에서 돌아올 때도 밀린 토큰 삭제를 다시 보내고,
  // 게이트를 통과한 계정이면 알림 설정·토큰 등록을 다시 맞춘다. 다른 기기에서
  // 푸시 토글 둘을 껐다 켜면 이 폰의 토큰도 지워져 있다. 너무 잦지 않게 최소 간격을 둔다
  // (notification-sync). 동의 현황은 알림 센터를 내렸다 올린 것(inactive → active)으로는 다시 읽지 않는다.
  const gatePassedRef = useLatestRef(gatePassed);
  const signedInRef = useLatestRef(status === 'signedIn');
  const videoOwnerRef = useLatestRef(videoOwner);
  useEffect(() => {
    let previous = AppState.currentState;
    const subscription = AppState.addEventListener('change', (next) => {
      const fromBackground = previous === 'background';
      previous = next;
      if (next !== 'active') return;
      void syncNotificationsOnForeground(gatePassedRef.current).catch(() => undefined);
      if (videoOwnerRef.current) {
        void resumeLibraryUploads(videoOwnerRef.current);
        void removeOldVideos();
      }
      if (fromBackground && signedInRef.current && consentStatusRef.current !== 'checking') {
        void recheckConsentEntryQuietly();
      }
    });
    return () => subscription.remove();
  }, [consentStatusRef, gatePassedRef, recheckConsentEntryQuietly, signedInRef, videoOwnerRef]);

  const finishLogin = useCallback(
    async (pair: TokenPair, provider: LoginProvider, providerName: string | null) => {
      const committed = await setTokens(
        pair.access_token,
        pair.refresh_token,
        pair.user,
      );
      if (!committed) return false;
      // 제공자가 준 이름은 저장하지 않는다. 프로필 화면의 이름 칸을 미리 채우는 데만 쓴다.
      setProviderNameHint(providerName);
      void lastProviderStore.remember(provider);
      resetConsentEntry();
      setSignup(null);
      setLoginNotice(null);
      setUser(pair.user);
      setStatus('signedIn');
      void loadConsentEntry().catch(() => undefined);
      void reloadProfile();
      return true;
    },
    [loadConsentEntry, reloadProfile, resetConsentEntry],
  );

  const signInWith = useCallback(
    async (provider: LoginProvider) => {
      try {
        const credential = await providerAdapter(provider).signIn();
        if (!credential) {
          logEvent('login_result', { provider, result: 'cancel' });
          return;
        }
        const response = await api.login(loginRequestBody(credential));
        let displayName = credential.displayName;
        if (displayName === undefined) displayName = null;
        const outcome = resolveLoginOutcome(response, {
          provider,
          displayName,
          now: Date.now(),
        });
        if (outcome.kind === 'signed_in') {
          const committed = await finishLogin(outcome.pair, provider, displayName);
          // committed=false는 사용자 취소가 아니라 동시에 일어난 로그인·로그아웃이 토큰 세대를 바꾼 경우다.
          let result: 'success' | 'superseded' = 'superseded';
          if (committed) result = 'success';
          logEvent('login_result', { provider, result, new_identity: false });
          return;
        }
        // 처음 온 신원. 서버에는 아직 아무 행도 없고 앱은 가입 토큰만 들고 동의 화면으로 간다.
        setLoginNotice(null);
        setSignup(outcome.signup);
        logEvent('login_result', { provider, result: 'success', new_identity: true });
      } catch (cause) {
        logEvent('login_result', { provider, result: 'failure', error_code: authErrorCode(cause) });
        const conflict = emailConflictNotice(cause);
        if (!conflict) throw cause;
        setLoginNotice(conflict);
      }
    },
    [finishLogin],
  );

  const cancelSignup = useCallback((notice?: LoginNotice) => {
    // 동의 화면에서 나가면 제공자가 준 이름도 함께 사라진다(애플은 다시 주지 않는다).
    setProviderNameHint(null);
    setSignup(null);
    setLoginNotice(notice ?? null);
  }, []);

  const submitSignup = useCallback(
    async (choices: ReadonlyMap<string, ConsentChoice>): Promise<boolean> => {
      if (!signup) return false;
      if (isSignupExpired(signup, Date.now())) {
        logEvent('signup_failed', { provider: signup.provider, error_code: 'invalid_signup_token' });
        cancelSignup();
        return false;
      }
      let pair: TokenPair;
      try {
        pair = await api.signup(
          signup.signupToken,
          buildSignupDecisions(signup.documents, choices),
        );
      } catch (cause) {
        logEvent('signup_failed', { provider: signup.provider, error_code: authErrorCode(cause) });
        if (signupFailureAction(cause) !== 'restart_login') throw cause;
        // 가입 토큰 만료는 안내 없이, 이메일 겹침은 팝업과 함께 로그인 버튼부터 다시 시작한다.
        cancelSignup(emailConflictNotice(cause) ?? undefined);
        return false;
      }
      // 가입 API가 통과한 순간 계정이 생긴다. 뒤의 기기 토큰 저장·프로필 입력과 구분한다.
      logEvent('signup_complete', { provider: signup.provider });
      await finishLogin(pair, signup.provider, signup.displayName);
      // 방금 만든 계정은 기록이 없다 — 서버 답을 기다리지 않고 홈·리딩·코칭을 첫 사용자 모양으로 바로 그린다.
      // 전에는 기억이 비어 있으면 기록을 다 받은 뒤에야 「뭐부터 해 볼까요?」가 떠 늦게 보였다(11/2 폰 QA).
      rememberSkeletonHints({ home: 'first', reading: 'empty', coaching: 'first' });
      return true;
    },
    [cancelSignup, finishLogin, signup],
  );

  const reloadSignupDocuments = useCallback(async () => {
    const { documents } = await api.consentDocuments();
    setSignup((current) => (current ? { ...current, documents } : current));
  }, []);

  const saveProfile = useCallback(
    async (payload: ProfilePayload) => {
      const me = await api.saveProfile(payload);
      applyMe(me);
      return me;
    },
    [applyMe],
  );

  const closeAccountUnder14 = useCallback(async () => {
    // 서버가 계정을 행째 지웠고 토큰도 죽었다. 기기의 계정 자료를 지우고 로그인으로 보낸다.
    setLoginNotice({ kind: 'notice', message: t('profileName.under14Closed') });
    await wipeClosedAccount(CLOSED_ACCOUNT_STEPS);
  }, []);

  const signOut = useCallback(async () => {
    const rt = getRefreshToken();
    // 순서가 계약이다: 푸시 토큰 삭제 → 리프레시 폐기 → 제공자 세션 정리 → 기기 토큰 삭제.
    // 앞이 실패해도 뒤는 간다 — 비행기 모드에서도 로그아웃된다(auth-session).
    await signOutBestEffort({
      // 로그아웃 뒤에 오는 알림은 다음 사용자의 화면에 뜬다. 지우지 못하면 기기에 적어 두었다가
      // 다음 실행 때 로그인 없이 다시 보낸다.
      deletePushToken: detachPushToken,
      serverLogout: async () => {
        if (rt) await api.logout(rt);
      },
      providerLogout: signOutProviders,
      cancelReminders,
      // 토큰이 지워지면 onTokensCleared 가 계정 캐시를 비우고 로그인 화면으로 보낸다. 마지막 로그인 제공자 기억은 남긴다.
      clearLocalSession: clearTokens,
    });
  }, []);

  const deleteAccount = useCallback(async () => {
    // 서버가 먼저다. api.deleteMe() 가 실패하면(네트워크·서버 오류) 기기를 건드리지 않고 예외를
    // 올린다 — 계정은 살아 있는데 기기에서만 로그아웃되면 탈퇴한 줄 알고 떠난다. 다시 눌러도
    // 안전하다(서버 처리가 멱등). 성공한 뒤에는 실패해도 계속 간다(auth-session).
    await withdrawAccount({
      // 구글은 서버가 ID 토큰만 받아 끊을 수단이 없어 앱이 탈퇴 요청 직전에 SDK 로 끊는다.
      // 애플·카카오·네이버는 서버가 끊는다.
      disconnectProviders,
      serverWithdraw: async () => {
        await api.deleteMe();
      },
      ...CLOSED_ACCOUNT_STEPS,
    });
  }, []);

  const clearLoginNotice = useCallback(() => setLoginNotice(null), []);

  const value = useMemo(
    () => ({
      status,
      user,
      consentEntry,
      consentBlocked,
      profile,
      signup,
      updateRequired,
      maintenance,
      recheckMaintenance,
      loginNotice,
      clearLoginNotice,
      signInWith,
      submitSignup,
      reloadSignupDocuments,
      cancelSignup,
      signOut,
      deleteAccount,
      refreshConsentEntry,
      reloadProfile,
      saveProfile,
      setMe: applyMe,
      closeAccountUnder14,
    }),
    [
      status,
      user,
      consentEntry,
      consentBlocked,
      profile,
      signup,
      updateRequired,
      maintenance,
      recheckMaintenance,
      loginNotice,
      clearLoginNotice,
      signInWith,
      submitSignup,
      reloadSignupDocuments,
      cancelSignup,
      signOut,
      deleteAccount,
      refreshConsentEntry,
      reloadProfile,
      saveProfile,
      applyMe,
      closeAccountUnder14,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within AuthProvider');
  return ctx;
}
