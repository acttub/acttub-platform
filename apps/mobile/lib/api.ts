import type {
  AdmissionsResponse,
} from './admissions';
import { normalizeAdmissions } from './admissions';
import { readGeneration, rememberReadIfCurrent } from './last-reads';
import { scriptTitle } from './reading/script-cards';
import { normalizeAuditions, type AuditionPostingList } from './auditions';
import type { CreateSampleScriptBody, ReviseSampleScriptBody, SampleScript } from './script-cocreate';
import type { ActiChatPage, ActiChatSendBody, ActiChatSendResult } from './acti-chat/chat';
import type { JournalAnswers, JournalUpdateBody, PracticeJournal } from './practice/journal';

import Constants from 'expo-constants';
// RN 기본 fetch 는 본문을 흘려 읽지 못한다. 코치 답 스트리밍에만 쓴다(네이티브 모듈 추가 없음, SDK 52+).
import { fetch as expoStreamFetch } from 'expo/fetch';
import {
  createUploadTask,
  FileSystemUploadType,
} from 'expo-file-system/legacy';

import {
  clearTokensIfCurrent,
  commitRefreshedTokens,
  emitAccountDeactivated,
  emitConsentRequired,
  emitMaintenance,
  emitProfileRequired,
  emitUpdateRequired,
  getAccessToken,
  getAuthSessionEpoch,
  getRefreshToken,
  waitForCredentialReady,
} from '@/lib/token-store';
import {
  ApiError,
  createApiRequestClient,
  type PostIdempotentOptions,
  type PostIdempotentStreamOptions,
} from '@/lib/api-request';
import { consentGate } from '@/lib/consent-gate';
import { newRequestId } from '@/lib/request-id';
import type { SignupDecision } from '@/lib/consent-entry-submission';
import type { TransferRequestBody } from '@/lib/guest-transfer';
import type { LoginRequestBody, LoginResponse } from '@/lib/login-flow';
import type {
  CreditPatch,
  CreditPayload,
  Portfolio,
  PortfolioCredit,
  PortfolioOrder,
  PortfolioPhotoIntent,
  PortfolioPhotoIntentRequest,
  PortfolioShare,
} from '@/lib/portfolio';
import type { ProfilePayload, ServerProfile } from '@/lib/profile-form';
import type { NotificationSettings } from '@/lib/push-policy';
import type { Video, VideoFilter, VideoIntentRequest, VideoIntentResponse, VideoListResponse } from '@/lib/library/types';
import type { ShareFrame, ShareFramePreview, ShareFrameVideo } from '@/lib/challenge/share';
import type {
  BlockedUser,
  ChallengeDetail,
  ChallengeListResponse,
  ChallengeTab,
  CreateChallengeBody,
  CreateEntryBody,
  EntriesResponse,
  EntryCard,
  EntryComment,
  EntryPatch,
  NotificationsResponse,
  EntrySort,
  CommentsResponse,
  CreateCommentBody,
  ReportBody,
  MyEntriesResponse,
  MyEntryCard,
} from '@/lib/challenge/types';
import type {
  CategoryListResponse,
  CommentListResponse,
  CommunityComment,
  CommunityImageIntent,
  CommunityPost,
  CommunityReportBody,
  CommunityReportReason,
  LikeResponse,
  PartnerRecruitBody,
  PartnerRecruitment,
  PostListResponse,
  PostUpdateBody,
  PostWriteBody,
} from '@/lib/community';
import type { FeedbackRequestBody, FeedbackRequestCreated, FeedbackVideo } from '@/lib/feedback-request';
import type { DirectConversation, DirectConversationList, DirectMessage, DirectMessageList } from '@/lib/messages';
import type { ReadingExampleListResponse, ReadingExampleStart } from '@/lib/reading/examples';
import type { ExampleAudioResponse } from '@/lib/reading/example-audio';
import type { ReadingRating, ReadingRatingBody } from '@/lib/reading/session-rating';
import type {
  CoachConversation,
  CoachReplyBody,
  CoachTurnResult,
  ContinuePracticeBody,
  CreatePracticeBody,
  CreateReadingPracticeBody,
  CreateTalkPracticeBody,
  FeedbackBody,
  GroupPatch,
  NoteRating,
  NoteRatingBody,
  Practice,
  PracticeDetail,
  PracticeGroupDetail,
  PracticeGroupFilter,
  PracticeGroupResponse,
  PracticeNote,
  PracticeResponse,
  PracticeStatus,
  PracticeAnalysis,
  CoachStreamCallbacks,
} from '@/lib/practice/types';
import { practiceGroupFromResponse } from '@/lib/practice/groups';
import type {
  CreateScriptBody,
  LineMemorization,
  ImportScriptBody,
  ImportTicket,
  MemorizationStatus,
  PatchScriptBody,
  PatchScriptLineBody,
  SplitScriptLineBody,
  InsertScriptLineBody,
  ProgressBody,
  ProgressResponse,
  ScriptDetail,
  ScriptImport,
  ScriptListResponse,
  ScriptUpload,
  SessionCard,
  SessionDetail,
  SessionRecording,
  StartSessionBody,
} from '@/lib/reading/types';
import { loadCloudVoiceEnabled, type CloudVoicePreset, type CloudVoiceStatus } from '@/lib/reading/cloud-voice';
import { rememberVoiceSet } from '@/lib/reading/voice-set';
import type { PronunciationState } from '@/lib/reading/pronunciation-report';
import type { ReadingVoiceCoaching } from '@/lib/reading/voice-coaching';
import type { VoiceModelFiles } from '@/lib/reading/tts/assets';
import type { NoticesResponse } from '@/lib/notices';
import type { PostersResponse } from '@/lib/poster';
import type { AdSlotPick } from '@/lib/ads';
import { currentLanguage, translate } from './i18n.ts';

import type { BillingMe } from '@/lib/billing';
import type { InviteMe } from '@/lib/invite';
export { ApiError } from '@/lib/api-request';
import type { DiscoveryPayload } from '@/lib/discovery';
import type { AirbridgeDevicePayload } from '@/lib/airbridge-device';
import type { SignupAttributionPayload } from '@/lib/signup-attribution';

/**
 * acttub v2 API (https://dev.acttub.com).
 * v1(Render, X-API-Key) → v2(Bearer JWT)로 전환.
 * - 인증: 소셜 로그인으로 받은 access/refresh 토큰. 401 시 refresh로 1회 자동 재발급 후 재시도.
 * - 업로드: multipart 직접 전송이 아니라 intent → presigned URL PUT → complete.
 * - 분석: 비동기 — 회차 생성 후 상태를 폴링해 ready·partial 결과를 기다린다.
 */
export const API_BASE_URL = process.env.EXPO_PUBLIC_API_URL ?? 'https://dev.acttub.com';
// 요청마다 보내는 클라이언트 종류와 판(X-Acttub-Client). 판은 app.json의 version이다.
// 이 헤더가 없으면 서버는 0.1.0 이전 빌드로 보고 426으로 답한다.
export const APP_VERSION = Constants.expoConfig?.version ?? '0.0.0';
const CLIENT_HEADER = `app/${APP_VERSION}`;
const requestClient = createApiRequestClient({
  baseUrl: API_BASE_URL,
  clientHeader: CLIENT_HEADER,
  fetchImpl: (...args) => fetch(...args),
  streamFetchImpl: (url, init) => expoStreamFetch(url, init as never) as unknown as Promise<Response>,
  getLanguage: currentLanguage,
  waitForCredentialReady,
  waitForConsentGate: consentGate.waitFor,
  getAccessToken,
  getRefreshToken,
  getAuthSessionEpoch,
  setTokens: commitRefreshedTokens,
  clearTokens: clearTokensIfCurrent,
  emitConsentRequired,
  emitProfileRequired,
  emitAccountDeactivated,
  emitUpdateRequired,
  emitMaintenance,
});

// ─── 도메인 타입 ────────────────────────────────────────────────────────────

/** 상황·인물·목표. 시작 요청의 scene과 같은 모양이다. */
export type SceneContext = {
  situation: string;
  character: string;
  goal: string;
};

/** 코치가 배우에 대해 기억하고 있는 한 칸. */
export type MemoryItem = {
  field: MemoryField;
  value: string;
  /** 참이면 배우가 직접 쓰거나 고친 칸이다. 코치는 이 칸을 덮지 않는다. */
  written_by_actor: boolean;
  /** 이 말이 나온 회차. 그 연습이 숨겨졌으면 null 이라 링크만 없다. */
  source_practice_id: string | null;
  updated_at: string;
};

/**
 * 화면에 여는 칸. 성별·나이는 0.1.0에서 프로필로 옮겼다(practice.memory) — 코치는 영상이나
 * 말투에서 그것을 추론하지 않고, 기억 화면은 연습에서 나온 넷만 다룬다.
 */
export type MemoryField = 'goal' | 'blockage' | 'speech_self' | 'speech_actual';

export type AnalysisReport = {
  report_type: 'analysis';
  title: string;
  actor_discovery: string;
  line_meaning: string;
  timing_reason: string;
  target_effect: string;
  next_take: { direction: string; tested: false };
  acting_caution: string;
  evidence: string[];
  uncertainties: string[];
  source_handoff_id: string;
};

export type ExpressionReport = {
  report_type: 'expression';
  title: string;
  blocked_point: string;
  expression_core: string;
  line_meaning: string;
  timing_reason: string;
  playable_action: string;
  effective_experiment: { instruction: string; tested: true };
  observed_change: string;
  next_take: string;
  acting_trap: string;
  actor_training: {
    title: string;
    purpose: string;
    duration_minutes: number;
    steps: string[];
    focus: string;
    success_check: string;
    tested: false;
  };
  evidence: string[];
  actor_words: string[];
  uncertainties: string[];
  source_handoff_ids: { analysis: string | null; expression: string };
};

export type PublicPracticeNote = {
  schema_version: 'acttub.public_practice_note.v1';
  report_type: 'practice_note';
  note_id: string;
  revision: number;
  title: string;
  summary: string | null;
  mode: 'action' | 'observation' | 'record_only';
  end_reason: 'actor_finished' | 'turn_budget' | 'interrupted' | 'system_failure';
  lifecycle: 'draft' | 'saved';
  record_ref: { record_id: string; version: number; duration_ms: number } | null;
  direction: { text: string; origin: 'actor_stated' | 'actor_selected' | 'coach_proposed' } | null;
  focus: { label: string; start_ms: number | null; end_ms: number | null; quote: string | null } | null;
  reading: string | null;
  practice: { proposal_id: string; selection: 'proposed' | 'selected'; instruction: string; comparison: string; keep: string | null } | null;
  attempts: { attempt_id: string; proposal_id: string; instruction: string;
    execution: 'unknown' | 'not_tried' | 'reported_tried';
    result: { direction: 'closer' | 'further' | 'mixed' | 'same' | 'unclear'; statement: string; basis: 'actor_report' } | null }[];
  open_points: string[];
  evidence: { id: string; kind: 'video_utterance' | 'video_observation' | 'record_limitation'; text: string; start_ms: number | null; end_ms: number | null }[];
};

export type BlockedReport = {
  report_type: 'blocked';
  reason:
    | 'confirmed_analysis_handoff_required'
    | 'confirmed_expression_handoff_required';
};

export type PracticeReport = AnalysisReport | ExpressionReport | BlockedReport | PublicPracticeNote;
// ─── 인증 타입 ──────────────────────────────────────────────────────────────

/** 문의 분류 — 서버 SupportInquiryRules.CATEGORIES 와 같다. 앱 문의·신고(11/3)는 usage·report·bug·billing·account·other 를 쓴다. */
export type SupportCategory = 'account' | 'billing' | 'refund' | 'usage' | 'bug' | 'report' | 'other' | 'feedback';

export type AuthUser = {
  id: string;
  email: string | null;
  status: 'active' | 'deactivated';
};

export type ConsentDocument = {
  id: string;
  type: string;
  version: string;
  title: string;
  body: string;
  required: boolean;
  published_at: string;
};

/** 결정 값은 둘뿐이다(서버 ConsentAction). 탈퇴 뒤 보관 동의 철회는 운영자가 declined로 기록한다. */
export type ConsentDecision = 'granted' | 'declined';

export type ConsentEntryDocument = ConsentDocument & {
  current_decision: ConsentDecision | null;
  decided_at?: string | null;
};

export type ConsentEntryStatus = 'allowed' | 'decision_required';

export type ConsentEntryResponse = {
  entry_status: ConsentEntryStatus;
  documents: ConsentEntryDocument[];
  undecided_documents: ConsentEntryDocument[];
};

export type TokenPair = {
  access_token: string;
  refresh_token: string;
  token_type: string;
  expires_in: number;
  user: AuthUser;
  pending_consents: ConsentDocument[];
};

/** GET /v2/me. 앱은 profile_complete로 프로필 입력 화면을 띄울지 정한다. */
export type MeResponse = AuthUser & {
  account_type: 'member' | 'guest';
  profile_complete: boolean;
  profile: ServerProfile | null;
};

export type CloudVoiceResponse = { audio_url: string; cached: boolean; expires_in: number };

// ─── 공통 요청 ────────────────────────────────────────────────────────────────

type ReqOpts = {
  auth?: boolean;
  timeoutMs?: number;
  requestId?: boolean;
  signal?: AbortSignal;
};

async function request<T>(
  path: string,
  init: RequestInit = {},
  opts: ReqOpts = {},
): Promise<T> {
  const headers = new Headers(init.headers);
  if (opts.requestId && !headers.has('X-Request-Id')) {
    headers.set('X-Request-Id', newRequestId());
  }
  return requestClient.request<T>(
    path,
    { ...init, headers },
    {
      auth: opts.auth,
      timeoutMs: opts.timeoutMs,
      signal: opts.signal,
    },
  );
}

function jsonInit(body: unknown, method: 'POST' | 'PUT' | 'PATCH' | 'DELETE' = 'POST'): RequestInit {
  return {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  };
}

export type ApiCallOptions = {
  signal?: AbortSignal;
};

function postIdempotent<T>(
  path: string,
  body: unknown,
  options: PostIdempotentOptions = {},
): Promise<T> {
  return requestClient.postIdempotent<T>(path, body, options);
}

function postIdempotentStream<T>(
  streamPath: string,
  path: string,
  body: unknown,
  options: PostIdempotentStreamOptions = {},
): Promise<T> {
  return requestClient.postIdempotentStream<T>(streamPath, path, body, options);
}

// ─── API ──────────────────────────────────────────────────────────────────────

export const api = {
  // 인증 -----------------------------------------------------------------------
  /** 서버가 켜 둔 로그인 제공자. 앱은 이 목록으로 로그인 버튼을 그린다. */
  authProviders(): Promise<{ providers: string[] }> {
    return request('/v2/auth/providers', {}, { auth: false, timeoutMs: 15_000 });
  },

  /**
   * 제공자가 준 자격 값으로 로그인한다. 응답은 어느 쪽이든 200이고 result로 가른다 —
   * 이미 있는 계정은 토큰을, 처음 온 신원은 가입 토큰과 동의 문서를 받는다.
   */
  login(body: LoginRequestBody): Promise<LoginResponse> {
    return request<LoginResponse>('/v2/auth/login', jsonInit(body), {
      auth: false,
      timeoutMs: 30_000,
    });
  },

  /** 가입 제출. 현재 판 모든 문서의 결정을 담아 통과하면 그 순간 계정이 생기고 토큰을 받는다. */
  signup(signupToken: string, decisions: SignupDecision[]): Promise<TokenPair> {
    return request<TokenPair>(
      '/v2/auth/signup',
      // 가입 화면은 만 14세 줄을 체크해야 제출 버튼이 켜지므로 제출이 곧 확인이다.
      jsonInit({ signup_token: signupToken, decisions, age_confirmed: true }),
      { auth: false, timeoutMs: 30_000 },
    );
  },

  logout(refreshToken: string): Promise<void> {
    return request<void>('/v2/auth/logout', jsonInit({ refresh_token: refreshToken }), {
      timeoutMs: 15_000,
    });
  },

  // 약관 -----------------------------------------------------------------------
  consentDocuments(): Promise<{ documents: ConsentDocument[] }> {
    return request('/v2/consents/documents', {}, { auth: false });
  },

  consentEntry(): Promise<ConsentEntryResponse> {
    return request('/v2/consents/entry', {}, { auth: true });
  },

  recordConsent(documentId: string, action: ConsentDecision): Promise<void> {
    return request<void>('/v2/consents', jsonInit({ document_id: documentId, action }), {
      requestId: true,
    });
  },

  /** 앱 첫 화면 공지 포스터(app.poster). 띄울지 마지막 판정은 lib/poster 의 pickPoster 가 한다. */
  getPosters(params: { platform: 'ios' | 'android'; locale: 'ko' | 'en'; app_version: string }): Promise<PostersResponse> {
    const query = new URLSearchParams(params);
    return request(`/v2/app/posters?${query.toString()}`, {}, { auth: true, timeoutMs: 10_000 });
  },

  /** 서버가 내려주는 앱 설정(SOMA-939). 로그인 없이 받는다 — 검사·기본값은 lib/app-config 의 parseAppConfig 가 한다. */
  getAppConfig(): Promise<unknown> {
    return request('/v2/app/config', {}, { auth: false, timeoutMs: 10_000 });
  },

  /** 앱 공지사항(SOMA-919). 팝업으로 떠 있는 공지와 끝난 공지를 공지한 날 늦은 순으로 받는다. */
  getNotices(params: { platform: 'ios' | 'android'; locale: 'ko' | 'en' }): Promise<NoticesResponse> {
    const query = new URLSearchParams(params);
    return request(`/v2/app/notices?${query.toString()}`, {}, { auth: true, timeoutMs: 10_000 });
  },

  /** 광고 칸 하나에 띄울 것(app.ads, SOMA-876). DIRECT·HOUSE·NETWORK·NONE 중 서버가 고른다. */
  getAdSlot(slot: string): Promise<AdSlotPick> {
    return request(`/v2/ads?${new URLSearchParams({ slot }).toString()}`, {}, { auth: true, timeoutMs: 8_000 });
  },

  /** 무료 코칭 한도 뒤 「광고 보고 1회 더」를 지금 보일까(SOMA-1067). 서버 스위치가 꺼져 있거나 대상이 아니면 false. */
  coachingRewardStatus(): Promise<{ available: boolean }> {
    return request('/v2/coaching-rewards', {}, { auth: true, timeoutMs: 8_000 });
  },

  /** 광고를 띄울 때 만든 요청 id 로 서버가 1회를 더했는가(SOMA-1067). */
  coachingRewardGranted(requestId: string): Promise<{ granted: boolean }> {
    return request(`/v2/coaching-rewards/requests/${encodeURIComponent(requestId)}`, {}, { auth: true, timeoutMs: 5_000 });
  },

  /** 직접·자체 광고 노출(한 사람·광고·하루 1회는 서버가 거른다)·클릭 기록. */
  recordAdEvent(adId: string, slot: string, event: 'impression' | 'click'): Promise<void> {
    return request<void>(`/v2/ads/${encodeURIComponent(adId)}/events`, jsonInit({ slot, event }), { timeoutMs: 8_000 });
  },

  // 앱 Pro 정기결제(SOMA-818) -------------------------------------------------
  /** 구독 상태와 Pro 권한. 서버가 결제 기능을 닫아 두었으면 404 billing_unavailable — 앱은 Pro 진입점을 숨긴다. */
  billingMe(): Promise<BillingMe> {
    return request('/v2/billing/me', {}, { auth: true, timeoutMs: 10_000 });
  },
  /**
   * 스토어 구독 동기화(2단계, RevenueCat). 구매·복원 뒤 부르면 서버가 RevenueCat 에서 이 사람의 상태를 다시 읽어 반영하고
   * me 와 같은 모양을 돌려준다. 여러 번 불러도 결과가 같다(멱등).
   */
  syncStorePurchases(): Promise<BillingMe> {
    return request('/v2/billing/store/sync', jsonInit({}), { auth: true, timeoutMs: 20_000 });
  },

  // 친구 초대(SOMA-865) --------------------------------------------------------
  /** 내 초대 코드와 코드 넣기 가능 여부. 서버가 기능을 닫아 두었으면 404 invite_unavailable — 앱은 초대 칸을 숨긴다. */
  inviteMe(): Promise<InviteMe> {
    return request('/v2/invite/me', {}, { auth: true, timeoutMs: 10_000 });
  },
  /** 받은 초대 코드 넣기. 거절은 404 invite_code_not_found, 409 own_invite_code·invite_already_redeemed·invite_window_closed. */
  redeemInviteCode(code: string): Promise<InviteMe> {
    return request('/v2/invite/redeem', jsonInit({ code }), { auth: true, timeoutMs: 10_000 });
  },


  /** 리딩 기기 목소리 모델(fp16 묶음)의 내려받을 임시 주소(SOMA-747). 서버에 없으면 404·503 — 앱은 원본 fp32 로 받는다. */
  getVoiceModel(): Promise<VoiceModelFiles> {
    return request('/v2/reading/voice-model', {}, { auth: true, timeoutMs: 10_000 });
  },

  /**
   * 예시 대본의 미리 만든 상대역 음성(임시 주소). 예시가 아니면 404 reading_example_audio_not_found — 부르는 쪽(example-audio)이
   * 오류를 모두 「예시 아님」으로 본다.
   */
  getExampleAudio(scriptId: string): Promise<ExampleAudioResponse> {
    return request(`/v2/reading/scripts/${encodeURIComponent(scriptId)}/example-audio`, {}, { auth: true, timeoutMs: 10_000 });
  },

  /** scope 를 주면 서버가 그 대본·회차가 무료 첫 리딩인지도 답한다(SOMA-917). 안 주면 예전과 같다. */
  async getCloudVoiceStatus(scope?: { scriptId?: string; sessionId?: string }): Promise<CloudVoiceStatus> {
    const query = new URLSearchParams();
    if (scope?.scriptId) query.set('script_id', scope.scriptId);
    if (scope?.sessionId) query.set('session_id', scope.sessionId);
    if (!(await loadCloudVoiceEnabled())) query.set('cloud_voice', 'off');
    const suffix = query.toString();
    const status = await request<CloudVoiceStatus>(`/v2/reading/voice/status${suffix ? `?${suffix}` : ''}`, {}, { auth: true, timeoutMs: 10_000 });
    rememberVoiceSet(status.voices);
    return status;
  },

  synthesizeCloudVoice(text: string, voice: CloudVoicePreset, sessionId?: string): Promise<CloudVoiceResponse> {
    return request('/v2/reading/voice', jsonInit({ text: text.trim(), voice, ...(sessionId ? { session_id: sessionId } : {}) }), { auth: true, timeoutMs: 30_000 });
  },

  // 내 계정 ---------------------------------------------------------------------
  /** 내 계정과 프로필. 게이트 밖이라 동의·프로필이 끝나기 전에도 읽힌다. */
  me(): Promise<MeResponse> {
    return request<MeResponse>('/v2/me', {}, { timeoutMs: 15_000 });
  },

  /** 프로필 여섯 항목을 한 번에 저장한다. 가입 게이트의 입력 화면과 설정의 수정이 함께 쓴다. */
  saveProfile(payload: ProfilePayload): Promise<MeResponse> {
    return request<MeResponse>(
      '/v2/me/profile',
      jsonInit(payload, 'PUT'),
      { timeoutMs: 15_000 },
    );
  },

  /** 프로필 사진을 올릴 주소. 앱이 줄인 JPEG 의 크기를 알린다(영상 업로드와 같은 방식). */
  createProfilePhotoIntent(input: {
    content_type: string;
    size_bytes: number;
  }): Promise<{ upload_url: string; expires_at: string }> {
    return request('/v2/me/photo', jsonInit(input), { timeoutMs: 30_000 });
  },

  /** 올리기가 끝났다고 알린다. 서버가 객체를 확인해 프로필 사진으로 바꾸고 옛 사진을 지운다. */
  completeProfilePhoto(): Promise<MeResponse> {
    return request<MeResponse>('/v2/me/photo/complete', { method: 'POST' }, { timeoutMs: 30_000 });
  },

  /** 프로필 사진을 지운다. 사진이 없어도 204다(멱등). */
  deleteProfilePhoto(): Promise<void> {
    return request<void>('/v2/me/photo', { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  /**
   * 회원탈퇴. 처음이든 다시든 200 과 최초 탈퇴 시각을 받는다.
   *
   * 서버는 행을 지우지 않고 이메일·이름·사진·소개·포트폴리오·로그인 연결을 파기하고
   * refresh 를 전부 끊는다. **되돌릴 수 없다.**
   *
   * 401 재시도를 막지 않는다 — 서버 처리가 멱등해서(이미 탈퇴한 계정이면 최초 탈퇴
   * 시각을 유지) 두 번 닿아도 결과가 같다. 막으면 액세스 토큰이 방금 만료된 사람만
   * 탈퇴에 실패한다. 탈퇴 도중 앱이 죽어 다시 눌러도 같은 200 이다.
   */
  deleteMe(): Promise<{ status: 'deactivated'; deactivated_at: string }> {
    return request('/v2/me', { method: 'DELETE' }, { timeoutMs: 30_000 });
  },

  // 포트폴리오 -----------------------------------------------------------------
  // 항목마다 따로 저장한다. 회원 전용이고 보호 기능이다(게스트는 403 member_only).
  /** 한 번도 편집하지 않았어도 빈 모양으로 200 이다. 배열은 저장된 순서다. */
  portfolio(): Promise<Portfolio> {
    return request<Portfolio>('/v2/portfolio', {}, { timeoutMs: 20_000 });
  },

  /** 소개글 저장. null 이나 빈 글로 지운다. 2,000자까지. */
  savePortfolioIntro(intro: string | null): Promise<Portfolio> {
    return request<Portfolio>(
      '/v2/portfolio/intro',
      jsonInit({ intro }, 'PUT'),
      { timeoutMs: 20_000 },
    );
  },

  /** 경력 추가. 맨 끝에 붙는다. 쉰한 번째는 422 portfolio_credit_limit_exceeded. */
  createPortfolioCredit(credit: CreditPayload): Promise<PortfolioCredit> {
    return request<PortfolioCredit>('/v2/portfolio/credits', jsonInit(credit), {
      timeoutMs: 20_000,
    });
  },

  /** 경력 수정. 보낸 항목만 바꾼다. */
  updatePortfolioCredit(
    creditId: string,
    patch: CreditPatch,
  ): Promise<PortfolioCredit> {
    return request<PortfolioCredit>(
      `/v2/portfolio/credits/${encodeURIComponent(creditId)}`,
      jsonInit(patch, 'PATCH'),
      { timeoutMs: 20_000 },
    );
  },

  /** 경력 삭제. 이미 지운 것을 다시 지우면 404 다. */
  deletePortfolioCredit(creditId: string): Promise<void> {
    return request<void>(
      `/v2/portfolio/credits/${encodeURIComponent(creditId)}`,
      { method: 'DELETE' },
      { timeoutMs: 15_000 },
    );
  },

  /** 경력 순서 바꾸기. 지금 있는 id 를 원하는 순서로 전부 보낸다(다르면 422 order_mismatch). */
  reorderPortfolioCredits(order: PortfolioOrder): Promise<Portfolio> {
    return request<Portfolio>(
      '/v2/portfolio/credits/order',
      jsonInit(order, 'PUT'),
      { timeoutMs: 20_000 },
    );
  },

  /** 포트폴리오 사진을 올릴 주소. 열한 번째는 422 portfolio_photo_limit_exceeded. */
  createPortfolioPhotoIntent(input: PortfolioPhotoIntentRequest): Promise<PortfolioPhotoIntent> {
    return request('/v2/portfolio/photos', jsonInit(input), { timeoutMs: 30_000 });
  },

  /** 올리기가 끝났다고 알린다. 서버가 객체를 확인하고 목록 맨 끝에 붙인다. */
  completePortfolioPhoto(photoId: string): Promise<Portfolio> {
    return request<Portfolio>(
      `/v2/portfolio/photos/${encodeURIComponent(photoId)}/complete`,
      { method: 'POST' },
      { timeoutMs: 30_000 },
    );
  },

  deletePortfolioPhoto(photoId: string): Promise<void> {
    return request<void>(
      `/v2/portfolio/photos/${encodeURIComponent(photoId)}`,
      { method: 'DELETE' },
      { timeoutMs: 15_000 },
    );
  },

  reorderPortfolioPhotos(order: PortfolioOrder): Promise<Portfolio> {
    return request<Portfolio>(
      '/v2/portfolio/photos/order',
      jsonInit(order, 'PUT'),
      { timeoutMs: 20_000 },
    );
  },

  /**
   * 공유 링크 켜기·끄기. 처음 켤 때 난수 slug 가 생기고, 꺼도 slug 는 남아 다시 켜면 같은
   * 주소가 열린다. 주소는 응답의 url 을 그대로 쓴다.
   */
  setPortfolioShare(enabled: boolean): Promise<PortfolioShare> {
    return request<PortfolioShare>(
      '/v2/portfolio/share',
      jsonInit({ enabled }, 'PUT'),
      { timeoutMs: 20_000 },
    );
  },

  // 대본 리딩 -------------------------------------------------------------------
  // 경로·필드는 리딩 스펙의 API 표(계획안)다. 계약이 굳으면(CONTRACT.md §6-14) lib/reading/types 와 함께 맞춘다.
  /** 내 대본 목록(최근 고친 순). q 는 제목·배역 이름만 찾는다 — 대사 본문은 찾지 않는다. */
  listReadingScripts(q?: string): Promise<ScriptListResponse> {
    const query = q ? `?q=${encodeURIComponent(q)}` : '';
    const askedAt = readGeneration();
    const read = request<ScriptListResponse>(`/v2/reading/scripts${query}`, {}, { timeoutMs: 20_000 }).then((r) => ({
      ...r,
      scripts: r.scripts.map((s) => ({ ...s, title: scriptTitle(s.title) })),
    }));
    // 검색 없는 전체 목록만 탭끼리 같이 쓴다(lib/last-reads).
    return q ? read : read.then((r) => rememberReadIfCurrent('readingScripts', r, askedAt));
  },

  /**
   * 대본 원본 파일을 올릴 자리. 50,000,000바이트 초과 422 script_file_too_large, 받지 않는 확장자 422
   * script_file_unreadable, 동의 없음 403 script_split_consent_required.
   */
  createScriptUpload(body: { file_name: string; byte_size: number }): Promise<ScriptUpload> {
    return request<ScriptUpload>('/v2/reading/uploads', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 올린 파일에서 서버가 글자를 뽑는다(다시 불러도 204). 못 뽑으면 422 script_file_unreadable, 100,000자 초과 script_too_long. */
  completeScriptUpload(uploadId: string): Promise<void> {
    return request<void>(`/v2/reading/uploads/${encodeURIComponent(uploadId)}/complete`, { method: 'POST' }, { timeoutMs: 60_000 });
  },

  /**
   * 서버 나누기 접수. 다시 보내지 않는다 — 하루 한도 429 를 기다려 다시 보내면 알림이 늦고, 끊긴 뒤 [다음]을 다시
   * 누르면 서버가 같은 글의 진행 중 작업을 돌려준다.
   */
  importScript(body: ImportScriptBody): Promise<ImportTicket> {
    return request<ImportTicket>('/v2/reading/imports', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 예시 대본 목록(서버가 미리 나눠 둔 것). 로그인·게스트 모두. 화면은 실패하면 내장 예시로 대신한다. */
  listReadingExamples(): Promise<ReadingExampleListResponse> {
    return request<ReadingExampleListResponse>('/v2/reading/examples', {}, { timeoutMs: 10_000 });
  },

  /**
   * 예시를 내 대본으로 복사한다(나누기·동의·하루 한도 없음). 처음이면 201, 같은 예시를 이미 들고 있으면 그 대본(200).
   * 대본 수 한도는 422 script_limit, 없는·꺼진 예시는 404 reading_example_not_found. 같은 request_id 재전송은 같은 대본.
   */
  startReadingExample(exampleId: string, body: { request_id: string }): Promise<ReadingExampleStart> {
    return postIdempotent<ReadingExampleStart>(`/v2/reading/examples/${encodeURIComponent(exampleId)}/start`, body, {
      requestId: body.request_id,
      timeoutMs: 20_000,
    });
  },

  // 찍을 대사 같이 만들기(SOMA-721) ----------------------------------------------------
  /**
   * 감정·상황·방향으로 생성 대본을 만든다. 모델이 1분 대본에 수십 초를 쓰므로 오래 기다린다. 자동 재전송은 하지 않는다 —
   * 같은 request_id 가 아직 만드는 중이면 409 sample_script_in_progress 다.
   */
  createSampleScript(body: CreateSampleScriptBody): Promise<SampleScript> {
    return request<SampleScript>('/v2/sample-scripts', jsonInit(body), { timeoutMs: 150_000 });
  },

  getSampleScript(id: string): Promise<SampleScript> {
    return request<SampleScript>(`/v2/sample-scripts/${encodeURIComponent(id)}`, {}, { timeoutMs: 20_000 });
  },

  /** 성공한 수정만 무료 3회. 실패하면 원본·횟수 그대로(502 sample_script_revision_failed). */
  reviseSampleScript(id: string, body: ReviseSampleScriptBody): Promise<SampleScript> {
    return request<SampleScript>(`/v2/sample-scripts/${encodeURIComponent(id)}/revisions`, jsonInit(body), { timeoutMs: 150_000 });
  },

  restoreSampleScript(id: string, version: number): Promise<SampleScript> {
    return request<SampleScript>(`/v2/sample-scripts/${encodeURIComponent(id)}/restore`, jsonInit({ version }), { timeoutMs: 20_000 });
  },

  /** 확정 — 「내 대본」(리딩)에 저장한다. 다시 불러도 같은 대본이다. */
  saveSampleScript(id: string): Promise<{ id: string; script_id: string }> {
    return request<{ id: string; script_id: string }>(`/v2/sample-scripts/${encodeURIComponent(id)}/save`, { method: 'POST' }, { timeoutMs: 20_000 });
  },

  // 액티한테 질문하기(SOMA-1423) ---------------------------------------------------------
  /** 내 채팅 기록 — 오래된 순. `before` 는 지금 맨 위 메시지 id 다(그보다 앞의 것을 받는다). */
  listActiChat(before?: string, limit?: number): Promise<ActiChatPage> {
    const query = new URLSearchParams();
    if (before) query.set('before', before);
    if (limit) query.set('limit', String(limit));
    const qs = query.toString();
    return request<ActiChatPage>(`/v2/acti-chat/messages${qs ? `?${qs}` : ''}`, {}, { timeoutMs: 15_000 });
  },

  /**
   * 질문을 보내고 액티 답을 그 자리에서 받는다(답 5~12초). 자동 재전송은 하지 않는다 — 실패하면 화면이 같은 request_id 로 다시
   * 보낸다. 같은 request_id 는 같은 답이고, 아직 답을 쓰는 중이면 409 acti_chat_in_progress 다.
   */
  sendActiChat(body: ActiChatSendBody): Promise<ActiChatSendResult> {
    return request<ActiChatSendResult>('/v2/acti-chat/messages', jsonInit(body), { timeoutMs: 60_000 });
  },

  getScriptImport(importId: string): Promise<ScriptImport> {
    return request<ScriptImport>(`/v2/reading/imports/${encodeURIComponent(importId)}`, {}, { timeoutMs: 10_000 });
  },

  /**
   * 옛 대본 옮기기의 저장(기기가 나눈 줄을 그대로). 같은 request_id·같은 본문이면 먼저 만든 대본을 돌려주고(200),
   * 다른 본문이면 422 request_fingerprint_mismatch. 연결이 끊기면 요청 계층이 같은 id 로 다시 보낸다.
   */
  createReadingScript(body: CreateScriptBody): Promise<ScriptDetail> {
    return postIdempotent<ScriptDetail>('/v2/reading/scripts', body, {
      requestId: body.request_id,
      timeoutMs: 60_000,
    });
  },

  /** 없는 것과 남의 것은 같은 404 다. */
  getReadingScript(scriptId: string): Promise<ScriptDetail> {
    return request<ScriptDetail>(`/v2/reading/scripts/${encodeURIComponent(scriptId)}`, {}, { timeoutMs: 20_000 });
  },

  /** 제목·배역 이름·목소리만 고친다(줄은 updateReadingScriptLine). 빈 이름·겹치는 이름은 422 invalid_characters. */
  updateReadingScript(scriptId: string, body: PatchScriptBody): Promise<ScriptDetail> {
    return request<ScriptDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}`,
      jsonInit(body, 'PATCH'),
      { timeoutMs: 20_000 },
    );
  },

  /**
   * 줄 하나의 종류·배역·글을 고친다(SOMA-669). 줄 id 는 그대로라 회차·녹음·외운 줄이 이어진다. 대사인데 배역이 없거나
   * 지문에 배역이면 422 invalid_line, 없는 줄은 404 line_not_found. 고친 대본 전체가 온다.
   */
  updateReadingScriptLine(scriptId: string, lineId: string, body: PatchScriptLineBody): Promise<ScriptDetail> {
    return request<ScriptDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}/lines/${encodeURIComponent(lineId)}`,
      jsonInit(body, 'PATCH'),
      { timeoutMs: 20_000 },
    );
  },

  /**
   * 줄 하나를 지운다(SOMA-785). 그 줄을 가리키던 회차 위치는 구간 안의 가까운 대사로 옮기고 그 줄의 녹음·외운 줄은 함께
   * 지워진다. 그 줄 하나뿐인 회차 구간이 있으면 422 empty_range, 대본의 마지막 줄이면 422 invalid_line. 고친 대본 전체가 온다.
   */
  deleteReadingScriptLine(scriptId: string, lineId: string): Promise<ScriptDetail> {
    return request<ScriptDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}/lines/${encodeURIComponent(lineId)}`,
      { method: 'DELETE' },
      { timeoutMs: 20_000 },
    );
  },

  /** 줄 하나를 둘로 나눈다(SOMA-785). 앞 글은 그 줄 id 에 남고 뒤 글은 바로 뒤 새 줄이 된다. 고친 대본 전체가 온다. */
  splitReadingScriptLine(scriptId: string, lineId: string, body: SplitScriptLineBody): Promise<ScriptDetail> {
    return request<ScriptDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}/lines/${encodeURIComponent(lineId)}/split`,
      jsonInit(body, 'POST'),
      { timeoutMs: 20_000 },
    );
  },

  /** 고른 줄 바로 아래에 새 줄을 넣는다(SOMA-816). 기존 줄 id 는 그대로다. 고친 대본 전체가 온다. */
  insertReadingScriptLineAfter(scriptId: string, lineId: string, body: InsertScriptLineBody): Promise<ScriptDetail> {
    return request<ScriptDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}/lines/${encodeURIComponent(lineId)}/insert-after`,
      jsonInit(body, 'POST'),
      { timeoutMs: 20_000 },
    );
  },

  /** 배역·줄·회차·녹음(객체 포함)·암기 상태가 함께 지워지고 되돌릴 수 없다. */
  deleteReadingScript(scriptId: string): Promise<void> {
    return request<void>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}`,
      { method: 'DELETE' },
      { timeoutMs: 20_000 },
    );
  },

  /**
   * 회차 시작(reading.session). 같은 대본의 진행 중 회차는 그대로 두고 새 회차를 만든다.
   * 같은 request_id 는 같은 회차 하나. 내 배역 없음·남의 배역 422 invalid_characters, 구간 안 내
   * 대사 없음·순서 뒤집힘 422 empty_range.
   */
  startReadingSession(scriptId: string, body: StartSessionBody): Promise<SessionDetail> {
    return postIdempotent<SessionDetail>(
      `/v2/reading/scripts/${encodeURIComponent(scriptId)}/sessions`,
      body,
      { requestId: body.request_id, timeoutMs: 30_000 },
    );
  },

  /** 그 대본의 회차 목록(최근순). */
  listReadingSessions(scriptId: string): Promise<{ sessions: SessionCard[] }> {
    const askedAt = readGeneration();
    return request<{ sessions: SessionCard[] }>(`/v2/reading/scripts/${encodeURIComponent(scriptId)}/sessions`, {}, { timeoutMs: 20_000 }).then(
      (r) => rememberReadIfCurrent(`readingSessions:${scriptId}`, r, askedAt),
    );
  },

  getReadingSession(sessionId: string): Promise<SessionDetail> {
    return request<SessionDetail>(`/v2/reading/sessions/${encodeURIComponent(sessionId)}`, {}, { timeoutMs: 20_000 });
  },

  /**
   * 진행 저장. 서버는 progress_seq 가 저장값보다 큰 요청만 반영하고 작거나 같으면 무시하고 현재 값을 200 으로
   * 돌려준다. completed 회차는 409 session_closed, 구간 밖·지문 줄은 422 invalid_line.
   */
  saveReadingProgress(sessionId: string, body: ProgressBody): Promise<ProgressResponse> {
    return request<ProgressResponse>(
      `/v2/reading/sessions/${encodeURIComponent(sessionId)}/progress`,
      jsonInit(body, 'PATCH'),
      { timeoutMs: 15_000 },
    );
  },

  /** 회차와 그 녹음(파일 포함)을 지운다. 암기 상태는 남는다. 없는 것·남의 것은 404. */
  deleteReadingSession(sessionId: string): Promise<void> {
    return request<void>(`/v2/reading/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' }, { timeoutMs: 20_000 });
  },

  /**
   * 내 대사 한 줄의 녹음을 multipart 한 요청으로 올린다(reading.recording). 같은 request_id 는 같은 결과(멱등),
   * 더 큰 attempt_no 만 같은 줄의 이전 녹음을 대체하고 작은 번호는 200 현재 값이다. 서버가 m4a 가 아니면 변환해
   * 저장하고, 변환 실패는 503 audio_conversion_failed 로 답한다(같은 request_id 로 재시도). 한도는 422
   * recording_too_long·recording_empty·recording_quota, 구간 밖·상대역·지문 줄은 422 invalid_line, 지워진 회차는 404.
   * 회차의 진행 상태와 분리돼 completed 회차에도 받는다.
   */
  uploadReadingRecording(
    sessionId: string,
    input: {
      request_id: string;
      line_id: string;
      attempt_no: number;
      duration_ms: number;
      transcript: string | null;
      transcript_source: 'stt' | 'none';
      audio: { name: string; type: string; bytes: () => Promise<Uint8Array> };
    },
  ): Promise<SessionRecording> {
    const form = new FormData();
    form.append('request_id', input.request_id);
    form.append('line_id', input.line_id);
    form.append('attempt_no', String(input.attempt_no));
    form.append('duration_ms', String(input.duration_ms));
    form.append('transcript_source', input.transcript_source);
    if (input.transcript !== null) form.append('transcript', input.transcript);
    // 전역 fetch(SDK 56 부터 expo/fetch)는 파일 파트를 bytes() 로 읽고 name·type 을 파일 이름과 Content-Type 으로 쓴다.
    // RN fetch 의 {uri} 파트는 읽지 못한다("Unsupported FormDataPart implementation"). 본문 Content-Type 은 경계와 함께 fetch 가 붙인다.
    form.append('audio', input.audio as unknown as Blob);
    return request<SessionRecording>(
      `/v2/reading/sessions/${encodeURIComponent(sessionId)}/recordings`,
      { method: 'POST', headers: { 'X-Request-Id': input.request_id }, body: form },
      { timeoutMs: 120_000 },
    );
  },

  /** 줄 하나의 암기 상태. 그 대본의 대사 줄이면 배역과 무관하게 받고, 지문·장면 줄은 422 invalid_line. */
  setLineMemorization(lineId: string, status: MemorizationStatus): Promise<LineMemorization> {
    return request<LineMemorization>(
      `/v2/reading/lines/${encodeURIComponent(lineId)}/memorization`,
      jsonInit({ status }, 'PUT'),
      { timeoutMs: 15_000 },
    );
  },

  // 웹 체험 자료 옮기기 ---------------------------------------------------------
  /**
   * 웹이 보여 준 여섯 자리 코드로 게스트의 자료를 이 회원으로 옮긴다. 기억이 둘 다 있는데
   * memory_choice 가 없으면 409 memory_choice_required — 아무것도 옮기지 않고 코드도 살아 있다.
   */
  transferGuestData(body: TransferRequestBody): Promise<{ transferred: boolean }> {
    return request('/v2/guest-transfers', jsonInit(body), { timeoutMs: 60_000 });
  },

  // 알림 설정 -------------------------------------------------------------------
  /** 알림 토글 셋. 프로필에 저장돼 폰을 바꿔도 유지된다. 가입 직후에는 셋 다 켜져 있다. */
  notificationSettings(): Promise<NotificationSettings> {
    return request('/v2/me/notification-settings', {}, { timeoutMs: 15_000 });
  },

  /**
   * 바꿀 토글만 보낸다. 응답은 토글 셋 전체다. 푸시 토글 둘이 다 꺼지면 서버가 그 회원의
   * 푸시 토큰을 전부 지운다.
   */
  updateNotificationSettings(patch: Partial<NotificationSettings>): Promise<NotificationSettings> {
    return request(
      '/v2/me/notification-settings',
      jsonInit(patch, 'PATCH'),
      { timeoutMs: 15_000 },
    );
  },

  // 푸시 알림 -------------------------------------------------------------------
  /**
   * 이 기기에서 새로 가입한 계정의 유입 광고(Airbridge 설치 귀속)를 적는다(SOMA-588). 계정마다 처음 온 값만
   * 남고 다시 보내도 204 다. 보내는 때는 lib/signup-attribution.ts 가 정한다.
   */
  recordSignupAttribution(payload: SignupAttributionPayload): Promise<void> {
    return request<void>(
      '/v2/me/signup-attribution',
      { ...jsonInit(payload), method: 'PUT' },
      { timeoutMs: 15_000 },
    );
  },

  /**
   * 서버가 Airbridge 에서 설치 귀속을 다시 가져오도록 기기 ID 를 한 번 넘긴다(SOMA-643). 서버가 귀속을 적거나 24시간이
   * 지나면 지운다. 다시 보내도 204 다. 보내는 때는 lib/airbridge-device.ts 가 정한다.
   */
  recordAirbridgeDevice(payload: AirbridgeDevicePayload): Promise<void> {
    return request<void>(
      '/v2/me/airbridge-device',
      { ...jsonInit(payload), method: 'PUT' },
      { timeoutMs: 15_000 },
    );
  },

  /**
   * 가입 직후 답한 "처음 어디서 알게 됐어요?"를 적는다(SOMA-649). 계정마다 처음 답만 남고 다시 보내도 204 다.
   * source=null 은 건너뜀이다. 보내는 때는 가입 게이트(app/profile-name.tsx)가 정한다.
   */
  recordDiscoveryAnswer(payload: DiscoveryPayload): Promise<void> {
    return request<void>(
      '/v2/me/discovery',
      { ...jsonInit(payload), method: 'PUT' },
      { timeoutMs: 15_000 },
    );
  },

  /**
   * 이 단말의 Expo push token 을 내 것으로 등록. 서버가 토큰 기준 upsert 라 멱등하다.
   * 보호 기능이라 동의와 프로필이 끝난 뒤에만 받는다(그 전에는 403).
   */
  registerPushToken(token: string, platform: 'ios' | 'android'): Promise<void> {
    return request<void>('/v2/push-tokens', jsonInit({ token, platform }), {
      timeoutMs: 15_000,
    });
  },

  /**
   * 이 단말의 토큰을 지운다. 없어도 204 — 멱등하다. **로그인 없이 보낸다** — 푸시 토큰을 갖고
   * 있다는 것이 본인 확인이다. 그래서 로그아웃 때 실패한 삭제를 다음 실행 때(기기에 액세스
   * 토큰이 없어도) 다시 보낼 수 있다.
   */
  unregisterPushToken(token: string): Promise<void> {
    return request<void>(
      '/v2/push-tokens',
      jsonInit({ token }, 'DELETE'),
      { auth: false, timeoutMs: 15_000 },
    );
  },

  /**
   * 푸시를 눌러 앱을 연 것을 남긴다(측정). 204. 동의가 남은 회원도 받는다. 게스트는 403.
   * 부르는 쪽(lib/push-open)이 기다리지 않고 실패를 삼킨다.
   */
  recordPushOpen(body: {
    kind: string;
    reminder_kind?: string;
    template_id?: string;
    platform?: 'ios' | 'android';
  }): Promise<void> {
    return request<void>('/v2/push-opens', jsonInit(body), { timeoutMs: 15_000 });
  },

  // 코치의 기억 -----------------------------------------------------------------
  /**
   * 코치가 나에 대해 기억하는 것 전부. 빈 칸은 행이 없으므로 4개보다 적게 온다.
   */
  actorMemory(): Promise<{ items: MemoryItem[] }> {
    return request('/v2/me/memory', {}, { timeoutMs: 15_000 });
  },

  /**
   * 한 칸을 고친다. 배우가 고친 칸은 이후 코치가 덮어쓰지 않는다.
   */
  saveActorMemory(field: MemoryField, value: string): Promise<MemoryItem> {
    return request(
      `/v2/me/memory/${encodeURIComponent(field)}`,
      jsonInit({ value }, 'PUT'),
      { timeoutMs: 15_000 },
    );
  },

  /** 한 칸을 지운다. 없는 칸을 지워도 성공이다. */
  deleteActorMemory(field: MemoryField): Promise<void> {
    return request<void>(
      `/v2/me/memory/${encodeURIComponent(field)}`,
      { method: 'DELETE' },
      { timeoutMs: 15_000 },
    );
  },

  /** 기억을 통째로 지운다. */
  deleteAllActorMemory(): Promise<void> {
    return request<void>('/v2/me/memory', { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  // 영상 보관함 -----------------------------------------------------------------
  // VideoDtos와 OpenAPI의 보관함 계약을 따른다.
  /**
   * 올릴 자리 받기(practice.record). 예약 장부가 request_id 를 보존해 재전송이 같은 자리를 돌려준다.
   * 100MiB·5분 초과는 422 video_too_large·video_too_long, 총량 초과는 422 video_quota.
   */
  createVideoIntent(body: VideoIntentRequest): Promise<VideoIntentResponse> {
    return postIdempotent<VideoIntentResponse>('/v2/videos/intents', body, { requestId: body.request_id, timeoutMs: 30_000 });
  },

  /**
   * 마무리 — videos 행(보관함 저장)을 만든다. 같은 request_id 의 재전송은 같은 영상이고, 자리가 만료됐으면(30분)
   * 422 upload_expired 라 처음부터 다시 올린다. 실제 바이트가 메타와 다르면 실패한다.
   */
  completeVideoIntent(intentId: string, requestId: string, opts: { faceMosaic?: boolean } = {}): Promise<Video> {
    // 얼굴 가리기를 켰으면 서버가 첫 질문용 미리 올리기(원본을 AI에 먼저 올림)를 하지 않는다.
    const body = opts.faceMosaic ? JSON.stringify({ face_mosaic: true }) : '{}';
    return request<Video>(
      `/v2/videos/intents/${encodeURIComponent(intentId)}/complete`,
      { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Request-Id': requestId }, body },
      { timeoutMs: 30_000 },
    );
  },

  /** 내 영상, 최신 저장순. 예시 영상은 섞지 않는다. filter 는 all·recent7·favorite. */
  listVideos(filter: VideoFilter = 'all', cursor?: string): Promise<VideoListResponse> {
    const query = new URLSearchParams({ filter });
    if (cursor) query.set('cursor', cursor);
    return request<VideoListResponse>(`/v2/videos?${query}`, {}, { timeoutMs: 20_000 });
  },

  /** 상세 — 서명 재생 주소(10분, 만료 시 재조회)와 사용처. 없는 것·남의 것은 404. */
  getVideo(videoId: string, options: ApiCallOptions = {}): Promise<Video> {
    return request<Video>(`/v2/videos/${encodeURIComponent(videoId)}`, {}, { timeoutMs: 20_000, signal: options.signal });
  },

  /** 참조가 있는 영상의 파일만 파기 — 회차·참여작 기록은 남고 재생만 막히며 총량에서 빠진다. */
  purgeVideoFile(videoId: string): Promise<Video> {
    return request<Video>(
      `/v2/videos/${encodeURIComponent(videoId)}/purge-file`,
      jsonInit({}),
      { timeoutMs: 20_000 },
    );
  },

  // 업로드 ---------------------------------------------------------------------
  /** presigned URL PUT. UploadTask를 노출해 화면 operation이 native 취소할 수 있게 한다. */
  startUploadToUrl(
    uploadUrl: string,
    fileUri: string,
    mimeType: string,
    /** 서버가 함께 준 PUT 머리(게시판 사진의 upload_headers 등). Content-Type 은 mimeType 이 기본이다. */
    extraHeaders: Record<string, string> = {},
  ): {
    result: Promise<{ kind: 'uploaded' } | { kind: 'cancelled' }>;
    cancel: () => Promise<void>;
  } {
    const task = createUploadTask(uploadUrl, fileUri, {
      httpMethod: 'PUT',
      uploadType: FileSystemUploadType.BINARY_CONTENT,
      headers: { 'Content-Type': mimeType, ...extraHeaders },
    });
    let cancelled = false;
    const result = (async () => {
      try {
        const response = await task.uploadAsync();
        if (cancelled || response === null || response === undefined) {
          return { kind: 'cancelled' as const };
        }
        if (response.status < 200 || response.status >= 300) {
          throw new ApiError(
            response.status,
            translate('errors.uploadFail'),
          );
        }
        return { kind: 'uploaded' as const };
      } catch (error) {
        if (cancelled) return { kind: 'cancelled' as const };
        throw error;
      }
    })();
    return {
      result,
      cancel: async () => {
        cancelled = true;
        await task.cancelAsync();
      },
    };
  },

  // 회차(연습) ------------------------------------------------------------------
  /**
   * 새 연습을 시작한다(practice.start). 보관함에서 확정된 영상으로만 되고, 회차 하나와 분석 작업
   * 하나가 한 트랜잭션으로 생긴다. 같은 request_id 의 재전송은 같은 회차이고, 같은 id 에 다른
   * 본문이면 422 request_fingerprint_mismatch 다. 확정 전 영상은 422 video_not_ready.
   */
  createPractice(body: CreatePracticeBody | CreateTalkPracticeBody | CreateReadingPracticeBody, options: ApiCallOptions = {}): Promise<Practice> {
    return postIdempotent<Practice>('/v2/practices', body, {
      requestId: body.request_id,
      timeoutMs: 30_000,
      signal: options.signal,
    });
  },

  /**
   * 같은 묶음의 다음 회차를 만든다(practice.resume). video_id 를 빼면 그 회차의 영상을 그대로
   * 쓰고(A1.2), 실으면 새 영상이다(A8.1). 묶음에 닫히지 않은 회차가 있으면 409
   * practice_in_progress 이고 본문은 코드뿐이라 회차 id 는 묶음 조회에서 얻는다.
   */
  continuePractice(
    practiceId: string,
    body: ContinuePracticeBody,
    options: ApiCallOptions = {},
  ): Promise<Practice> {
    return postIdempotent<Practice>(
      `/v2/practices/${encodeURIComponent(practiceId)}/continue`,
      body,
      { requestId: body.request_id, timeoutMs: 30_000, signal: options.signal },
    );
  },

  /** 묶음 목록. 진행 중 회차 id 가 있으면 그 회차로 복귀시킨다. */
  /**
   * 연습한 날짜(한국 시간 YYYY-MM-DD, 오래된 순, SOMA-1003). 「연습 1회」 기준으로 서버가 센다 — 리딩은 앱이 최근 대본만
   * 받으므로, 재설치·새 로그인 뒤에도 지난 날이 빠지지 않게 이걸 함께 쓴다.
   */
  practiceDays(options: ApiCallOptions = {}): Promise<{ days: string[] }> {
    return request<{ days: string[] }>('/v2/practices/days', {}, { signal: options.signal });
  },

  async listPracticeGroups(
    filter: PracticeGroupFilter = 'all',
    options: ApiCallOptions = {},
  ): Promise<{ groups: PracticeGroupDetail[] }> {
    const askedAt = readGeneration();
    const response = await request<{ groups: PracticeGroupResponse[] }>(
      `/v2/practices?filter=${filter}`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
    const result = { groups: response.groups.map(practiceGroupFromResponse) };
    // 전체 묶음은 홈·코칭·커뮤니티·프로필이 같이 쓴다(lib/last-reads).
    return filter === 'all' ? rememberReadIfCurrent('practiceGroups', result, askedAt) : result;
  },

  async getPractice(practiceId: string, options: ApiCallOptions = {}): Promise<PracticeDetail> {
    const practice = await request<PracticeResponse>(
      `/v2/practices/${encodeURIComponent(practiceId)}`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
    // 재생은 독립 자산에서 읽는다. 파일 조회가 실패해도 장면·노트·대화는 열 수 있다.
    const video = practice.video_id ? await api.getVideo(practice.video_id, options).catch(() => null) : null;
    return {
      ...practice,
      scene: { situation: practice.situation, character: practice.character, goal: practice.goal },
      blockage: { category: practice.blockage_category, detail: practice.blockage_detail, note: practice.blockage_note },
      playback_url: video?.purged_at ? null : video?.playback_url ?? null,
      video_purged: Boolean(video?.purged_at),
    };
  },

  /** 묶음 상세(A1.2) — 회차 흐름·마지막 대화·영상. */
  async getPracticeGroup(rootId: string, options: ApiCallOptions = {}): Promise<PracticeGroupDetail> {
    // 서버는 묶음 전체를 목록에 싣는다. /{root_id}/group은 PATCH 전용이다.
    const { groups } = await api.listPracticeGroups('all', options);
    const group = groups.find(item => item.root_id === rootId);
    if (!group) throw new ApiError(404, translate('history.groupLoadFail'), 'practice_not_found');
    return group;
  },

  /** 묶음 속성(즐겨찾기·숨김·제목). 숨김은 묶음 전체이고 노트·대화·기억은 지우지 않는다. */
  async patchPracticeGroup(rootId: string, patch: GroupPatch): Promise<PracticeGroupDetail> {
    const group = await request<PracticeGroupResponse>(
      `/v2/practices/${encodeURIComponent(rootId)}/group`,
      jsonInit(patch, 'PATCH'),
      { timeoutMs: 20_000 },
    );
    return practiceGroupFromResponse(group);
  },

  /**
   * 묶음 영구 삭제 — 묶음·노트·코치 대화·영상이 모든 목록에서 사라지고 되돌릴 수 없다.
   * 내 것이 아니거나 이미 지워졌으면 404 practice_not_found 인데, 지우려던 결과와 같으니 성공으로 본다.
   */
  async deletePracticeGroup(rootId: string): Promise<void> {
    try {
      await request<void>(`/v2/practices/${encodeURIComponent(rootId)}/group`, { method: 'DELETE' }, { timeoutMs: 20_000 });
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) return;
      throw e;
    }
  },

  /** 회차 진행 상태(A10 폴링). 작업 상태와 분석 결과 상태는 다른 것이다. */
  getPracticeStatus(practiceId: string, options: ApiCallOptions = {}): Promise<PracticeStatus> {
    return request<PracticeStatus>(
      `/v2/practices/${encodeURIComponent(practiceId)}/status`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
  },

  /** 분석 공개 요약(practice.analyze). 코치 화면 위 「AI가 본 장면」 한 줄이 읽는다. 분석이 없으면 404 analysis_not_found. */
  getPracticeAnalysis(practiceId: string, options: ApiCallOptions = {}): Promise<PracticeAnalysis> {
    return request<PracticeAnalysis>(
      `/v2/practices/${encodeURIComponent(practiceId)}/analysis`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
  },

  /** "그만두기" — 작업을 failed/cancelled 로 끝낸다. 연습을 숨기지 않는다. */
  cancelPractice(practiceId: string, options: ApiCallOptions = {}): Promise<PracticeStatus> {
    return request<PracticeStatus>(
      `/v2/practices/${encodeURIComponent(practiceId)}/cancel`,
      jsonInit({}),
      { requestId: true, timeoutMs: 20_000, signal: options.signal },
    );
  },

  /**
   * 실패한 회차를 명시적으로 다시 시도한다 — 새 작업이 생기고 stage 가 analyzing 으로 돌아간다.
   * 다른 진행 중 회차가 있으면 409 practice_in_progress.
   */
  retryPracticeAnalysis(practiceId: string, options: ApiCallOptions & { requestId?: string } = {}): Promise<Practice> {
    const requestId = options.requestId ?? newRequestId();
    return postIdempotent<Practice>(
      `/v2/practices/${encodeURIComponent(practiceId)}/analyze`,
      { request_id: requestId },
      { requestId, timeoutMs: 30_000, signal: options.signal },
    );
  },

  // 대화(practice.coach) --------------------------------------------------------
  /**
   * 회차의 대화를 시작한다. 회차에 대화는 하나이고, 열린 대화가 있으면 같은 대화를 돌려준다.
   * 같은 request_id 재전송은 같은 대화다. 분석이 끝나지 않았으면 409 analysis_not_ready.
   */
  startConversation(practiceId: string, requestId: string, stream?: CoachStreamCallbacks): Promise<CoachTurnResult> {
    return postIdempotentStream<CoachTurnResult>(
      '/v2/coach/start/stream',
      '/v2/coach/start',
      { practice_id: practiceId, request_id: requestId },
      { requestId, timeoutMs: 120_000, ...stream },
    );
  },

  /**
   * 답을 보낸다. revision 이 어긋나면 409 conversation_conflict 라 화면은 입력을 보존하고
   * 최신 대화를 다시 읽는다. 닫힌 대화면 409 conversation_closed.
   */
  replyToCoach(body: CoachReplyBody, stream?: CoachStreamCallbacks): Promise<CoachTurnResult> {
    return postIdempotentStream<CoachTurnResult>('/v2/coach/reply/stream', '/v2/coach/reply', body, {
      requestId: body.request_id,
      timeoutMs: 120_000,
      ...stream,
    });
  },

  /**
   * 정리까지 마친 대화를 같은 대화로 다시 연다(SOMA-782 「대화 이어하기」). 새 회차·새 대화가 아니라 새 코칭으로 세지 않는다.
   * 이미 열려 있으면 그대로 돌려준다. 409: conversation_conflict(다시 읽기) · conversation_limit_reached(응답 상한 가까움) ·
   * conversation_not_resumable(옛 갈래 등 이어 갈 수 없음).
   */
  continueConversation(conversationId: string, revision: number | null): Promise<CoachTurnResult> {
    return request<CoachTurnResult>(
      `/v2/coach/conversations/${encodeURIComponent(conversationId)}/continue`,
      jsonInit({ revision }),
      { timeoutMs: 20_000 },
    );
  },

  /** 충돌 뒤 다시 읽기·앱 재시작 때 쓰는 대화 조회. */
  getConversation(conversationId: string, options: ApiCallOptions = {}): Promise<CoachConversation> {
    return request<CoachConversation>(
      `/v2/coach/conversations/${encodeURIComponent(conversationId)}`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
  },

  // 연습 노트(practice.note) ------------------------------------------------------
  /** 회차의 노트. 없으면 404(대화가 짧아 노트를 만들지 않은 회차). */
  getPracticeNote(practiceId: string, options: ApiCallOptions = {}): Promise<PracticeNote> {
    return request<PracticeNote>(
      `/v2/practices/${encodeURIComponent(practiceId)}/note`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
  },

  /**
   * 노트 평가. 노트 하나에 한 행이고 다시 보내면 덮어쓴다(comment 를 빼면 한 줄도 비운다). 같은 request_id·같은
   * 본문의 재전송은 같은 답이다. 없는·남의·노트 없는 회차는 404 note_not_found.
   */
  /** 리딩 발음 보고서(SOMA-606, 실험). 허용 밖이면 404 pronunciation_not_available. 처음 물으면 서버가 채점을 줄 세운다. */
  getPronunciationReport(sessionId: string): Promise<PronunciationState> {
    return request<PronunciationState>(`/v2/reading/sessions/${encodeURIComponent(sessionId)}/pronunciation`, {}, { timeoutMs: 15_000 });
  },

  /** 리딩 녹음으로 바로 코칭(SOMA-791) 가능 여부. 스위치 꺼짐·없는 회차는 404 — 호출한 쪽이 카드를 숨긴다. */
  getReadingVoiceCoaching(sessionId: string): Promise<ReadingVoiceCoaching> {
    return request<ReadingVoiceCoaching>(`/v2/reading/sessions/${encodeURIComponent(sessionId)}/voice-coaching`, {}, { timeoutMs: 10_000 });
  },

  /** 리딩 평가(reading.session, SOMA-661) — 리딩 회차 하나에 사람 하나, 다시 보내면 덮어쓴다. */
  putReadingSessionRating(sessionId: string, body: ReadingRatingBody): Promise<ReadingRating> {
    return request<ReadingRating>(
      `/v2/reading/sessions/${encodeURIComponent(sessionId)}/rating`,
      jsonInit(body, 'PUT'),
      { timeoutMs: 15_000 },
    );
  },

  // 배우 일지(practice.journal, SOMA-720) -------------------------------------------
  /** 그 회차의 배우 일지. 없으면 404 journal_not_found. */
  getPracticeJournal(practiceId: string): Promise<PracticeJournal> {
    return request<PracticeJournal>(`/v2/practices/${encodeURIComponent(practiceId)}/journal`, {}, { timeoutMs: 20_000 });
  },

  /**
   * 고정 질문 4개의 답으로 일지를 만든다. 서버가 코칭 대화로 자동 칸을 만들므로 오래 걸릴 수 있다(모델 두 번까지).
   * 회차에 일지가 이미 있으면 다시 만들지 않고 그 일지를 준다(200) — 같은 답의 재전송이 안전하다.
   */
  createPracticeJournal(practiceId: string, answers: JournalAnswers): Promise<PracticeJournal> {
    return request<PracticeJournal>(
      `/v2/practices/${encodeURIComponent(practiceId)}/journal`,
      jsonInit({ answers }, 'POST'),
      { timeoutMs: 90_000 },
    );
  },

  /** 고친 일지 저장 — 배우 답 전체와 자동 칸 전체를 보낸다. */
  updatePracticeJournal(practiceId: string, body: JournalUpdateBody): Promise<PracticeJournal> {
    return request<PracticeJournal>(
      `/v2/practices/${encodeURIComponent(practiceId)}/journal`,
      jsonInit(body, 'PUT'),
      { timeoutMs: 20_000 },
    );
  },

  putNoteRating(practiceId: string, body: NoteRatingBody): Promise<NoteRating> {
    return request<NoteRating>(
      `/v2/practices/${encodeURIComponent(practiceId)}/note/rating`,
      jsonInit(body, 'PUT'),
      { timeoutMs: 15_000 },
    );
  },

  // 이탈 설문(practice.feedback) --------------------------------------------------
  /** 소감 접수. 건너뛰기도 본문 없는 행으로 남는다. 실패해도 나가기를 막지 않는다. */
  submitPracticeFeedback(body: FeedbackBody): Promise<{ id: string }> {
    return postIdempotent<{ id: string }>('/v2/practice-feedback', body, {
      requestId: body.request_id,
      timeoutMs: 20_000,
    });
  },

  // 챌린지(specs/challenge) ---------------------------------------------------------
  /**
   * 대사 목록. 탭은 인기·최신·종료·내 챌린지이고 q 는 2자 이상일 때만 보낸다(대사·작품·참여작
   * 작성자 이름만 찾는다). 오늘의 챌린지는 featured 로 따로 온다(인기·최신 탭에서만 고정).
   * 게스트는 403 member_only.
   */
  listChallenges(
    params: { tab: ChallengeTab; q?: string; cursor?: string } = { tab: 'popular' },
    options: ApiCallOptions = {},
  ): Promise<ChallengeListResponse> {
    const query = new URLSearchParams({ tab: params.tab });
    if (params.q) query.set('q', params.q);
    if (params.cursor) query.set('cursor', params.cursor);
    const askedAt = readGeneration();
    const read = request<ChallengeListResponse>(`/v2/challenges?${query.toString()}`, {}, {
      timeoutMs: 20_000,
      signal: options.signal,
    });
    // 첫 장(검색·이어 받기 아님)의 인기·끝난 목록만 남긴다 — 커뮤니티 탭을 처음 열 때 바로 그린다(lib/last-reads).
    if (params.q || params.cursor) return read;
    if (params.tab === 'popular') return read.then((r) => rememberReadIfCurrent('challengesPopular', r, askedAt));
    if (params.tab === 'ended') return read.then((r) => rememberReadIfCurrent('challengesEnded', r, askedAt));
    return read;
  },

  /** 대사 상세 + 집계. review·hidden·deleted 챌린지는 남의 눈에 404 다. */
  getChallenge(challengeId: string, options: ApiCallOptions = {}): Promise<ChallengeDetail> {
    return request<ChallengeDetail>(`/v2/challenges/${encodeURIComponent(challengeId)}`, {}, {
      timeoutMs: 20_000,
      signal: options.signal,
    });
  },

  /**
   * 대사 등록(A16.2). 같은 request_id 재전송은 같은 챌린지이고, 같은 대사로 진행 중 챌린지가
   * 있으면 422 duplicate_challenge, 하루 3개를 넘기면 429 daily_challenge_limit 다.
   */
  createChallenge(body: CreateChallengeBody): Promise<ChallengeDetail> {
    return postIdempotent<ChallengeDetail>('/v2/challenges', body, {
      requestId: body.request_id,
      timeoutMs: 30_000,
    });
  },

  /** 참여작이 없는 자기 챌린지만 지울 수 있다(422 challenge_has_entries). */
  deleteChallenge(challengeId: string): Promise<void> {
    return request<void>(`/v2/challenges/${encodeURIComponent(challengeId)}`, { method: 'DELETE' }, { timeoutMs: 20_000 });
  },

  /**
   * 참여작 목록(A17 랭킹·A15 피드). 좋아요순은 처음 조회한 순서를 10분 고정하고, 정렬 기준이
   * 바뀌면 410 cursor_expired 라 새로 조회한다.
   */
  listChallengeEntries(
    challengeId: string,
    params: { sort: EntrySort; cursor?: string; fromEntry?: string } = { sort: 'likes' },
    options: ApiCallOptions = {},
  ): Promise<EntriesResponse> {
    const query = new URLSearchParams({ sort: params.sort });
    if (params.cursor) query.set('cursor', params.cursor);
    if (params.fromEntry) query.set('from_entry', params.fromEntry);
    return request<EntriesResponse>(
      `/v2/challenges/${encodeURIComponent(challengeId)}/entries?${query.toString()}`,
      {},
      { timeoutMs: 20_000, signal: options.signal },
    );
  },

  /**
   * 챌린지 참여(A18.1·A18.2). 영상은 파일이 남아 있는 확정된 본인 영상이어야 하고 60초 이내다.
   * 같은 요청 id 재전송은 같은 참여작이고, 같은 영상으로 같은 챌린지에 또 올리면 422
   * duplicate_entry, 종료된 챌린지면 422 challenge_closed 다.
   */
  createEntry(challengeId: string, body: CreateEntryBody): Promise<MyEntryCard> {
    return postIdempotent<MyEntryCard>(`/v2/challenges/${encodeURIComponent(challengeId)}/entries`, body, {
      requestId: body.request_id,
      timeoutMs: 30_000,
    });
  },

  /** 캡션·공개 범위 고치기. 작성자만 되고 신고 숨김·종료 뒤 공개 전환은 422 다. */
  updateEntry(entryId: string, patch: EntryPatch): Promise<MyEntryCard> {
    return request<MyEntryCard>(
      `/v2/entries/${encodeURIComponent(entryId)}`,
      jsonInit(patch, 'PATCH'),
      { timeoutMs: 20_000 },
    );
  },

  /** 참여작만 지운다 — 영상은 보관함에 남는다. */
  deleteEntry(entryId: string): Promise<void> {
    return request<void>(`/v2/entries/${encodeURIComponent(entryId)}`, { method: 'DELETE' }, { timeoutMs: 20_000 });
  },

  /**
   * 조회수 사건. 3초 이상 재생된 사건마다 한 번 보내고 같은 event_id 는 한 번만 반영된다.
   * 실패해도 재생을 막지 않으므로 화면은 결과를 기다리지 않는다.
   */
  recordEntryView(entryId: string, eventId: string): Promise<void> {
    return request<void>(
      `/v2/entries/${encodeURIComponent(entryId)}/views`,
      jsonInit({ event_id: eventId }),
      { timeoutMs: 10_000 },
    );
  },

  // 반응(challenge.react) ---------------------------------------------------------
  /**
   * 좋아요 켜기·끄기. 멱등이라 두 번 켜도 하나이고 없는 것을 꺼도 200 이다. 자기 참여작은
   * 422 self_like, 비공개·삭제·숨김·차단 관계는 404 다.
   */
  likeEntry(entryId: string, liked: boolean): Promise<{ like_count: number; liked: boolean }> {
    return request<{ like_count: number; liked: boolean }>(
      `/v2/entries/${encodeURIComponent(entryId)}/like`,
      { method: liked ? 'PUT' : 'DELETE' },
      { requestId: true, timeoutMs: 15_000 },
    );
  },

  /** 저장(개인 북마크) 켜기·끄기. 자기 참여작은 422 self_save 이고 알림을 만들지 않는다. */
  saveEntry(entryId: string, saved: boolean): Promise<{ saved: boolean }> {
    return request<{ saved: boolean }>(
      `/v2/entries/${encodeURIComponent(entryId)}/save`,
      { method: saved ? 'PUT' : 'DELETE' },
      { requestId: true, timeoutMs: 15_000 },
    );
  },

  /** 공유 링크가 가리키는 참여작 하나. 볼 수 없으면 404 다(개인 노출 조건). */
  getEntry(entryId: string): Promise<EntryCard & { challenge_id: string }> {
    return request<EntryCard & { challenge_id: string }>(
      `/v2/entries/${encodeURIComponent(entryId)}`,
      {},
      { timeoutMs: 20_000 },
    );
  },

  /**
   * 내 참여작에 공유 프레임을 씌운 영상(SOMA-1156). 만드는 중이면 rendering(202)이라 같은 요청을 다시 보낸다.
   * 실패는 failed 로 한 번 오고 다음 요청이 다시 만든다. 남의 것은 404 다.
   */
  requestShareFrame(entryId: string, frame: Exclude<ShareFrame, 'none'>): Promise<ShareFrameVideo> {
    return request<ShareFrameVideo>(
      `/v2/entries/${encodeURIComponent(entryId)}/share-frames`,
      jsonInit({ frame }),
      { timeoutMs: 20_000 },
    );
  },

  /** 공유 프레임 미리보기 그림 주소(서버 영상과 같은 틀). none 은 틀 없이 장면만이다. */
  getShareFramePreview(entryId: string, frame: ShareFrame): Promise<ShareFramePreview> {
    return request<ShareFramePreview>(
      `/v2/entries/${encodeURIComponent(entryId)}/share-frames/${encodeURIComponent(frame)}/preview`,
      {},
      { timeoutMs: 30_000 },
    );
  },

  /** 댓글 목록 — 최신순 20개씩. 차단·숨김은 서버가 거른다(내 숨김 댓글은 "확인 중"으로 온다). */
  listComments(entryId: string, cursor?: string): Promise<CommentsResponse> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    return request<CommentsResponse>(`/v2/entries/${encodeURIComponent(entryId)}/comments${query}`, {}, { timeoutMs: 20_000 });
  },

  /** 댓글 쓰기. 같은 요청 id 재전송은 같은 댓글이고 하루 100개를 넘기면 429 다. */
  createComment(entryId: string, body: CreateCommentBody): Promise<EntryComment> {
    return postIdempotent<EntryComment>(`/v2/entries/${encodeURIComponent(entryId)}/comments`, body, {
      requestId: body.request_id,
      timeoutMs: 20_000,
    });
  },

  /** 본인 댓글만 지운다(남의 댓글은 404). 본문은 파기되고 목록에서 빠진다. */
  deleteComment(commentId: string): Promise<void> {
    return request<void>(`/v2/comments/${encodeURIComponent(commentId)}`, { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  // 신고·차단(challenge.report · challenge.block) --------------------------------
  /** 참여작·댓글·챌린지 신고. 본인 것은 422 self_report, 볼 수 없는 대상은 404 다. */
  createReport(body: ReportBody): Promise<{ id: string; status: string }> {
    return postIdempotent<{ id: string; status: string }>('/v2/reports', body, {
      requestId: body.request_id,
      timeoutMs: 20_000,
    });
  },

  /**
   * 앱 안 의견 보내기(SOMA-953). 웹 문의 접수(POST /v2/support/inquiries)에 category 'feedback' 으로 보낸다.
   * 한 IP 10분 5건을 넘으면 429 다.
   */
  sendFeedback(body: { email: string; body: string; category?: SupportCategory }): Promise<{ id: string; created_at: string }> {
    return request<{ id: string; created_at: string }>(
      '/v2/support/inquiries',
      jsonInit({ category: body.category ?? 'feedback', email: body.email, body: body.body }),
      { auth: true, timeoutMs: 15_000 },
    );
  },

  /** 사람 차단 켜기·끄기. 멱등이고 자기 자신은 422 self_block 이다. 상대에게 알리지 않는다. */
  blockUser(userId: string, blocked: boolean): Promise<void> {
    return request<void>(
      `/v2/me/blocks/${encodeURIComponent(userId)}`,
      { method: blocked ? 'PUT' : 'DELETE' },
      { requestId: true, timeoutMs: 15_000 },
    );
  },

  listBlocks(): Promise<{ users: BlockedUser[] }> {
    return request<{ users: BlockedUser[] }>('/v2/me/blocks', {}, { timeoutMs: 20_000 });
  },

  // 연습 영상 피드백 요청(SOMA-1307) ------------------------------------------------
  /** 내 영상으로 질문 칸에 요청 글을 올린다. 404 video_not_found·422 video_not_ready(영상 없음·파기), 422 community_contact_info. */
  createFeedbackRequest(body: FeedbackRequestBody): Promise<FeedbackRequestCreated> {
    return request<FeedbackRequestCreated>('/v2/community/feedback-requests', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 요청 글의 영상 상태와 짧은 재생 주소(10분). 볼 때마다 새로 받는다. */
  communityFeedbackVideo(postId: string): Promise<FeedbackVideo> {
    return request<FeedbackVideo>(`/v2/community/posts/${encodeURIComponent(postId)}/feedback-video`, {}, { timeoutMs: 20_000 });
  },

  /** 글쓴이가 영상 공개를 철회한다. 글·댓글은 남고 영상만 막힌다. */
  withdrawFeedbackVideo(postId: string): Promise<void> {
    return request<void>(`/v2/community/posts/${encodeURIComponent(postId)}/feedback-video`, { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  // 배우 게시판(SOMA-873, /v2/community) ----------------------------------------------
  /** 분류 목록. 화면은 서버가 준 분류를 그대로 칩으로 그린다. */
  communityCategories(): Promise<CategoryListResponse> {
    return request<CategoryListResponse>('/v2/community/categories', {}, { timeoutMs: 15_000 });
  },

  /** 글 목록 — 최신순 커서. `category` 가 비면 전체다. 차단한 사람의 글은 서버가 뺀다. */
  communityPosts(params: { category?: string; challengeId?: string; cursor?: string | null; limit?: number; recruiting?: boolean } = {}): Promise<PostListResponse> {
    const query = new URLSearchParams();
    if (params.category) query.set('category', params.category);
    // 한 대사(챌린지)에 묶인 글만 본다(SOMA-1308). 문구가 아니라 챌린지 id 로 거른다.
    if (params.challengeId) query.set('challenge_id', params.challengeId);
    // 모집 중인 연습 파트너 모집 글만(SOMA-1309). 마감한 글·일반 글은 서버가 뺀다.
    if (params.recruiting) query.set('recruiting', 'true');
    if (params.cursor) query.set('cursor', params.cursor);
    // 비우면 서버 기본 쪽 크기(20). 홈은 인기 글을 고르려고 조금 더 받는다(lib/home-board).
    if (params.limit) query.set('limit', String(params.limit));
    const qs = query.toString();
    return request<PostListResponse>(`/v2/community/posts${qs ? `?${qs}` : ''}`, {}, { timeoutMs: 20_000 });
  },

  communityPost(postId: string): Promise<CommunityPost> {
    return request<CommunityPost>(`/v2/community/posts/${encodeURIComponent(postId)}`, {}, { timeoutMs: 20_000 });
  },

  /**
   * 게시판 사진 올릴 주소. 받은 upload_url 로 upload_headers 를 붙여 PUT 한 뒤 completeCommunityImage 로 끝을 알린다
   * (포트폴리오 사진과 같은 순서).
   */
  createCommunityImageIntent(input: { mime_type: string; size_bytes: number }): Promise<CommunityImageIntent> {
    return request<CommunityImageIntent>('/v2/community/images', jsonInit(input), { timeoutMs: 30_000 });
  },

  /** 사진 올리기가 끝났다고 알린다. 서버가 객체를 확인해야 글에 붙일 수 있다. */
  completeCommunityImage(imageId: string): Promise<unknown> {
    return request<unknown>(`/v2/community/images/${encodeURIComponent(imageId)}/complete`, { method: 'POST' }, { timeoutMs: 30_000 });
  },

  /**
   * 글 올리기. 제목·내용에 전화번호·메신저 ID 가 있으면 422 community_contact_info, 사진이 6장 이상이면 400 too_many_images,
   * 남의·안 끝난 사진 id 면 400 invalid_image 다.
   */
  createCommunityPost(body: PostWriteBody): Promise<CommunityPost> {
    return request<CommunityPost>('/v2/community/posts', jsonInit(body), { timeoutMs: 20_000 });
  },

  /**
   * 연습 파트너 모집 글 올리기(SOMA-1309) — 자유 칸에 실명으로 올라가고 모집 칸이 함께 남는다. 제목·내용·역할·시간대에 연락처가 있으면
   * 422 community_contact_info, 모집 칸이 비었거나 연습 방식이 모르는 값이면 400 invalid_recruitment 다.
   */
  createPartnerRecruitment(body: PartnerRecruitBody): Promise<CommunityPost> {
    return request<CommunityPost>('/v2/community/partner-recruitments', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 모집 마감 — 글쓴이만(남이면 403 not_author). 이미 마감했으면 그대로 돌려준다. */
  closePartnerRecruitment(postId: string): Promise<PartnerRecruitment> {
    return request<PartnerRecruitment>(
      `/v2/community/posts/${encodeURIComponent(postId)}/recruitment/close`,
      { method: 'POST' },
      { timeoutMs: 15_000 },
    );
  },

  /** 내 글 고치기 — 제목·내용·사진 목록을 바꾼다(분류는 그대로). */
  updateCommunityPost(postId: string, body: PostUpdateBody): Promise<CommunityPost> {
    return request<CommunityPost>(`/v2/community/posts/${encodeURIComponent(postId)}`, jsonInit(body, 'PATCH'), {
      timeoutMs: 20_000,
    });
  },

  deleteCommunityPost(postId: string): Promise<void> {
    return request<void>(`/v2/community/posts/${encodeURIComponent(postId)}`, { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  /** 좋아요 켜기·끄기. 응답의 수와 내 상태로 화면을 맞춘다. */
  likeCommunityPost(postId: string, liked: boolean): Promise<LikeResponse> {
    return request<LikeResponse>(
      `/v2/community/posts/${encodeURIComponent(postId)}/likes`,
      { method: liked ? 'POST' : 'DELETE' },
      { timeoutMs: 15_000 },
    );
  },

  communityComments(postId: string, cursor?: string | null): Promise<CommentListResponse> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    return request<CommentListResponse>(`/v2/community/posts/${encodeURIComponent(postId)}/comments${query}`, {}, {
      timeoutMs: 20_000,
    });
  },

  createCommunityComment(
    postId: string,
    body: { body: string; parent_comment_id?: string | null; anonymous?: boolean },
  ): Promise<CommunityComment> {
    return request<CommunityComment>(`/v2/community/posts/${encodeURIComponent(postId)}/comments`, jsonInit(body), {
      timeoutMs: 20_000,
    });
  },

  deleteCommunityComment(commentId: string): Promise<void> {
    return request<void>(`/v2/community/comments/${encodeURIComponent(commentId)}`, { method: 'DELETE' }, { timeoutMs: 15_000 });
  },

  reportCommunityContent(body: CommunityReportBody): Promise<void> {
    return request<void>('/v2/community/reports', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 게시판 차단 — 그 사람의 글·댓글이 내 목록에서 빠진다. */
  blockCommunityUser(userId: string): Promise<void> {
    return request<void>('/v2/community/blocks', jsonInit({ user_id: userId }), { timeoutMs: 15_000 });
  },

  // 배우끼리 1:1 메시지(SOMA-1039, /v2/messages) ------------------------------------------
  /**
   * 대화를 연다. 두 사람의 대화가 이미 있으면 그 대화(200), 새 대화는 201 이다. 자기 자신 400, 없는 상대 404, 보이지 않는 글
   * 404 post_not_found, 차단 403 message_blocked, 하루 21번째 429 daily_conversation_limit.
   */
  startDirectConversation(body: { user_id: string; post_id?: string }): Promise<DirectConversation> {
    return request<DirectConversation>('/v2/messages/conversations', jsonInit(body), { timeoutMs: 20_000 });
  },

  /** 메시지가 있는 내 대화, 최근 것부터. */
  listConversations(cursor?: string | null): Promise<DirectConversationList> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    return request<DirectConversationList>(`/v2/messages/conversations${query}`, {}, { timeoutMs: 20_000 });
  },

  /** 대화방 머리 — 상대, 시작 글, 보낼 수 있는지. 참여자가 아니면 404. */
  conversation(conversationId: string): Promise<DirectConversation> {
    return request<DirectConversation>(`/v2/messages/conversations/${encodeURIComponent(conversationId)}`, {}, { timeoutMs: 20_000 });
  },

  /** 대화의 메시지, 최근 것부터. `cursor` 로 더 옛 것을 읽는다. */
  listMessages(conversationId: string, cursor?: string | null): Promise<DirectMessageList> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    return request<DirectMessageList>(`/v2/messages/conversations/${encodeURIComponent(conversationId)}/messages${query}`, {}, {
      timeoutMs: 20_000,
    });
  },

  /** 보낸다. 같은 요청 id 의 재전송은 같은 메시지다(다시 보내기도 처음 id 를 쓴다). 하루 301번째는 429. */
  sendMessage(conversationId: string, body: { request_id: string; body: string }): Promise<DirectMessage> {
    return postIdempotent<DirectMessage>(`/v2/messages/conversations/${encodeURIComponent(conversationId)}/messages`, body, {
      requestId: body.request_id,
      timeoutMs: 20_000,
    });
  },

  /** 지금까지 온 메시지를 읽은 것으로 둔다. */
  markConversationRead(conversationId: string): Promise<void> {
    return request<void>(`/v2/messages/conversations/${encodeURIComponent(conversationId)}/read`, { method: 'POST' }, {
      timeoutMs: 15_000,
    });
  },

  /** 대화(상대) 신고. 같은 대화를 다시 신고하면 409. */
  reportConversation(conversationId: string, body: { reason: CommunityReportReason; detail?: string }): Promise<void> {
    return request<void>(`/v2/messages/conversations/${encodeURIComponent(conversationId)}/reports`, jsonInit(body), {
      timeoutMs: 20_000,
    });
  },

  /** 프로필 「메시지」 배지 — 상대가 보냈고 아직 읽지 않은 메시지 수. */
  unreadMessageCount(): Promise<{ unread_count: number }> {
    return request<{ unread_count: number }>('/v2/messages/unread-count', {}, { timeoutMs: 15_000 });
  },

  // 알림함(challenge.notification) -------------------------------------------------
  /** 묶음 20개씩, 묶음의 최신 사건 순. 토글을 꺼도 여기에는 쌓인다. */
  listNotifications(cursor?: string): Promise<NotificationsResponse> {
    // include=community: 게시판 댓글·답글 알림도 받는다(SOMA-1304). 빼면 서버는 챌린지 알림만 준다.
    const query = `?include=community${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`;
    return request<NotificationsResponse>(`/v2/me/notifications${query}`, {}, { timeoutMs: 20_000 });
  },

  /**
   * 읽음 표시. 묶음을 열면 그 묶음의 사건 전부가, "모두 읽음"은 요청 시각·id 까지가 읽음이 된다
   * (그 뒤 도착한 것은 읽지 않음으로 남는다).
   */
  readNotifications(body: { group_keys?: string[]; all_before?: { created_at: string; id: string } }): Promise<void> {
    return request<void>(
      '/v2/me/notifications/read',
      jsonInit(body),
      { requestId: true, timeoutMs: 15_000 },
    );
  },

  /** 탭 배지 — 읽지 않은 묶음 수다. */
  unreadNotificationCount(): Promise<{ count: number }> {
    return request<{ count: number }>('/v2/me/notifications/unread-count?include=community', {}, { timeoutMs: 15_000 });
  },

  /** 저장한 참여작(A15.5). 비공개·운영 숨김은 목록에서 빠지고 행은 남는다. */
  listSavedEntries(cursor?: string): Promise<{ entries: EntryCard[]; my_entry_count: number; saved_count: number }> {
    const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : '';
    return request(`/v2/me/saved-entries${query}`, {}, { timeoutMs: 20_000 });
  },

  /**
   * 내 참여작(P03). 분류별 수(counts)는 서버가 전체로 세고 목록은 20개씩이다(삭제된 것은 오지 않는다). visibility 로
   * 한 분류만 받을 수 있다.
   */
  listMyChallengeEntries(
    visibility?: 'public' | 'private' | 'under_review',
    cursor?: string,
  ): Promise<MyEntriesResponse> {
    const query = new URLSearchParams();
    if (visibility) query.set('visibility', visibility);
    if (cursor) query.set('cursor', cursor);
    const suffix = query.toString() ? `?${query.toString()}` : '';
    const askedAt = readGeneration();
    const read = request<MyEntriesResponse>(`/v2/me/challenge-entries${suffix}`, {}, { timeoutMs: 20_000 });
    // 분류·이어 받기 없는 첫 장만 홈·커뮤니티·프로필이 같이 쓴다(lib/last-reads).
    return visibility || cursor ? read : read.then((r) => rememberReadIfCurrent('myChallengeEntries', r, askedAt));
  },

  // 입시 ----------------------------------------------------------------------
  // 공개 정보다. 가입 전에도 보여야 재방문 이유가 된다.
  async admissions(): Promise<AdmissionsResponse> {
    const data = await request<AdmissionsResponse>('/v2/admissions', {}, {
      auth: false,
      timeoutMs: 20_000,
    });
    return normalizeAdmissions(data);
  },

  /** 대학 하나만. 상세 화면이 쉰 곳치 공고를 통째로 받을 이유가 없다. */
  async admissionsByUniversity(universityId: string): Promise<AdmissionsResponse> {
    const data = await request<AdmissionsResponse>(
      `/v2/admissions/${encodeURIComponent(universityId)}`,
      {},
      { auth: false, timeoutMs: 20_000 },
    );
    return normalizeAdmissions(data);
  },

  // 오디션 공고 -----------------------------------------------------------------
  // 공개 정보다(app.audition). 기능이 꺼진 서버는 빈 items를 준다.
  async auditions(): Promise<AuditionPostingList> {
    const data = await request<AuditionPostingList>('/v2/auditions', {}, {
      auth: false,
      timeoutMs: 20_000,
    });
    return normalizeAuditions(data);
  },
};
