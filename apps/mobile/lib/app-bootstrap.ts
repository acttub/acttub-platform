import type { PendingAnalysisHandle } from './pending-analysis.ts';

export type BootstrapRoute =
  | '/update-required'
  | '/maintenance'
  | '/login'
  | '/consent'
  | '/profile-name'
  | '/(tabs)'
  | {
      // 분석 대기는 코치 화면 안이다(SOMA-778).
      pathname: '/coach';
      params: {
        recoveryKey: string;
        practiceId: string;
      };
    };

export type BootstrapRecoveryParams = {
  recoveryKey?: string | string[];
  practiceId?: string | string[];
};

export function resolveAnalyzingBootstrapRoute(
  pathname: string,
  currentParams: BootstrapRecoveryParams,
  target: Extract<BootstrapRoute, { pathname: '/coach' }>,
): 'replace' | 'complete' {
  return pathname === target.pathname &&
    currentParams.recoveryKey === target.params.recoveryKey &&
    currentParams.practiceId === target.params.practiceId
    ? 'complete'
    : 'replace';
}

export type BootstrapStage =
  | 'update-gate'
  | 'maintenance-gate'
  | 'auth-gate'
  | 'signup-gate'
  | 'consent-gate'
  | 'profile-gate'
  | 'pending-recovery'
  | 'done';

export type ConsentEntryGateStatus =
  | 'checking'
  | 'error'
  | 'allowed'
  | 'decision_required';

/** 서버의 profile_complete를 읽은 결과. 읽기 전(checking)에는 탭으로 보내지 않는다. */
export type ProfileGateStatus = 'checking' | 'error' | 'required' | 'complete';

export type BootstrapStepInput = {
  /** 426을 받았다. 이 빌드로는 더 쓸 수 없어 다른 모든 판정보다 먼저다. */
  updateRequired?: boolean;
  /** 점검 Worker 가 503 maintenance 로 답했다. 풀릴 때까지 다른 판정보다 먼저다(업데이트 다음). */
  maintenance?: boolean;
  authStatus: 'loading' | 'signedIn' | 'signedOut';
  /** 처음 온 신원이 가입 토큰을 들고 동의 화면에 있다. 계정은 아직 없다. */
  signupPending?: boolean;
  userId: string | null;
  consentEntryStatus: ConsentEntryGateStatus;
  profileStatus: ProfileGateStatus;
  recoveryStatus: 'loading' | 'ready';
  recoveryOwner: string | null;
  pending: PendingAnalysisHandle | null;
};

export type BootstrapStep = {
  stage: BootstrapStage;
  route: BootstrapRoute | null;
};

export type RecoveryConsentGate = string | number | boolean | null;

export function recoveryStatusForConsentGate(
  recovery: {
    status: 'loading' | 'ready';
    consentGate: RecoveryConsentGate;
  },
  currentConsentGate: RecoveryConsentGate,
): 'loading' | 'ready' {
  return recovery.consentGate === currentConsentGate
    ? recovery.status
    : 'loading';
}

/** update → maintenance → auth → consent → profile → owner별 pending recovery 순서로만 done에 도달한다. */
/**
 * 루트 게이트가 "이미 보낸 세션인가"를 가르는 키. 키가 없으면 게이트는 기다린다(아무 데도 보내지 않는다).
 * 로그인했지만 사용자를 아직 못 읽었거나 앱이 켜지는 중이면 키가 없다.
 */
export function bootstrapSessionKey(
  status: BootstrapStepInput['authStatus'],
  userId: string | null,
): string | null {
  if (status === 'signedIn') return userId ? `signedIn:${userId}` : null;
  if (status === 'signedOut') return 'signedOut';
  return null;
}

export function resolveBootstrapStep(input: BootstrapStepInput): BootstrapStep {
  if (input.updateRequired) {
    return { stage: 'update-gate', route: '/update-required' };
  }
  if (input.maintenance) {
    return { stage: 'maintenance-gate', route: '/maintenance' };
  }
  if (input.authStatus === 'loading') {
    return { stage: 'auth-gate', route: null };
  }
  if (input.authStatus === 'signedOut') {
    return input.signupPending
      ? { stage: 'signup-gate', route: '/consent' }
      : { stage: 'auth-gate', route: '/login' };
  }
  if (!input.userId) {
    return { stage: 'auth-gate', route: null };
  }
  if (input.consentEntryStatus === 'checking') {
    return { stage: 'consent-gate', route: null };
  }
  if (
    input.consentEntryStatus === 'error' ||
    input.consentEntryStatus === 'decision_required'
  ) {
    // 재동의는 화면이 아니라 홈 위 팝업으로 묻는다(_layout의 ReconsentPopup).
    return { stage: 'consent-gate', route: '/(tabs)' };
  }
  if (input.profileStatus === 'checking') {
    return { stage: 'profile-gate', route: null };
  }
  if (input.profileStatus === 'error' || input.profileStatus === 'required') {
    return { stage: 'profile-gate', route: '/profile-name' };
  }
  if (
    input.recoveryStatus !== 'ready' ||
    input.recoveryOwner !== input.userId
  ) {
    return { stage: 'pending-recovery', route: null };
  }
  if (input.pending) {
    return {
      stage: 'done',
      route: {
        pathname: '/coach',
        params: {
          recoveryKey: input.pending.key,
          practiceId: input.pending.record.practice_id,
        },
      },
    };
  }
  return { stage: 'done', route: '/(tabs)' };
}
