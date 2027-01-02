import Constants from 'expo-constants';
// RN 기본 fetch 는 본문을 흘려 읽지 못한다. 코치 답 스트리밍에만 쓴다(네이티브 모듈 추가 없음, SDK 52+).
import { fetch as expoStreamFetch } from 'expo/fetch';
import { createUploadTask, FileSystemUploadType } from 'expo-file-system/legacy';

import type { Filled, Schema } from '@/lib/api/schema';
import type { paths } from '@/lib/api/v2-schema';
import { ApiError, createApiRequestClient } from '@/lib/api-request';
import type { ShareFrame } from '@/lib/challenge/share';
import type { ChallengeTab, EntrySort } from '@/lib/challenge/types';
import { consentGate } from '@/lib/consent-gate';
import type { SignupDecision } from '@/lib/consent-entry-submission';
import type { Video, VideoFilter, VideoListResponse } from '@/lib/library/types';
import { practiceGroupFromResponse } from '@/lib/practice/groups';
import type { PracticeJournal } from '@/lib/practice/journal';
import type {
  CoachConversation,
  CoachReplyBody,
  CoachStreamCallbacks,
  CoachTurnResult,
  GroupPatch,
  Practice,
  PracticeAnalysis,
  PracticeDetail,
  PracticeGroupFilter,
  PracticeGroupResponse,
  PracticeNote,
  PracticeResponse,
  PracticeStatus,
} from '@/lib/practice/types';
import { loadCloudVoiceEnabled, type CloudVoiceStatus } from '@/lib/reading/cloud-voice';
import type { PronunciationState } from '@/lib/reading/pronunciation-report';
import type { VoiceModelFiles } from '@/lib/reading/tts/assets';
import type { MemorizationStatus, SessionCard, SessionDetail } from '@/lib/reading/types';
import { rememberVoiceSet } from '@/lib/reading/voice-set';
import { newRequestId } from '@/lib/request-id';
import type { SampleScript } from '@/lib/script-cocreate';
import * as tokens from '@/lib/token-store';
import { normalizeAdmissions } from './admissions';
import { normalizeAuditions } from './auditions';
import { currentLanguage, translate } from './i18n.ts';
import { dropTouched } from '@/lib/kept-reads';
import { noteWrite, readGeneration, rememberReadIfCurrent, type LastReadKey } from './last-reads';
import { scriptTitle } from './reading/script-cards';

export { ApiError } from '@/lib/api-request';

/**
 * acttub v2 API (https://dev.acttub.com).
 * - 인증: 소셜 로그인으로 받은 access/refresh 토큰. 401 시 refresh로 1회 자동 재발급 후 재시도.
 * - 업로드: multipart 직접 전송이 아니라 intent → presigned URL PUT → complete.
 * - 분석: 비동기 — 회차 생성 후 상태를 폴링해 ready·partial 결과를 기다린다.
 */
export const API_BASE_URL = process.env.EXPO_PUBLIC_API_URL ?? 'https://dev.acttub.com';
// 요청마다 보내는 클라이언트 종류와 판(X-Acttub-Client). 판은 app.json의 version이다.
// 이 헤더가 없으면 서버는 0.1.0 이전 빌드로 보고 426으로 답한다.
export const APP_VERSION = Constants.expoConfig?.version ?? '0.0.0';

/** 서버를 바꾸는 요청이 끝나면(실패해도 — 서버는 받았을 수 있다) 알린다. 화면이 그 앞에 받은 답을 새 것으로 치지 않게. */
function notingWrite(url: string, init: RequestInit | undefined, sent: Promise<Response>): Promise<Response> {
  if (init?.method && init.method !== 'GET') {
    dropTouched(url.slice(API_BASE_URL.length), sent);
    void sent.then(noteWrite, noteWrite);
  }
  return sent;
}

const client = createApiRequestClient({
  ...tokens,
  baseUrl: API_BASE_URL,
  clientHeader: `app/${APP_VERSION}`,
  fetchImpl: (url, init) => notingWrite(String(url), init, fetch(url, init)),
  streamFetchImpl: (url, init) => notingWrite(String(url), init, expoStreamFetch(url, init as never) as unknown as Promise<Response>),
  getLanguage: currentLanguage,
  waitForConsentGate: consentGate.waitFor,
  setTokens: tokens.commitRefreshedTokens,
  clearTokens: tokens.clearTokensIfCurrent,
});

// ─── 계약에서 끌어오는 타입 ────────────────────────────────────────────────────

/** 코치가 배우에 대해 기억하고 있는 한 칸. */
export type MemoryItem = Schema<'ActorMemoryItem'>;

/**
 * 화면에 여는 칸. 성별·나이는 0.1.0에서 프로필로 옮겼다(practice.memory) — 코치는 영상이나
 * 말투에서 그것을 추론하지 않는다. 뒤의 speech_ 두 칸은 이제 코치가 채우지 않는 옛 칸이다.
 */
export type MemoryField = MemoryItem['field'];

/** 문의 분류. 앱 문의·신고(11/3)는 usage·report·bug·billing·account·other 를 쓴다. */
export type SupportCategory = Schema<'SupportInquiryRequest'>['category'];

export type AuthUser = Schema<'AuthUser'>;
export type ConsentDocument = Schema<'ConsentDocument'>;
/** 결정 값은 둘뿐이다(서버 ConsentAction). 탈퇴 뒤 보관 동의 철회는 운영자가 declined로 기록한다. */
export type ConsentDecision = Schema<'ConsentAction'>;
export type ConsentEntryDocument = Schema<'ConsentEntryDocument'>;
export type ConsentEntryResponse = Schema<'ConsentEntryResponse'>;
export type TokenPair = Schema<'SignedInResponse'>;
/** GET /v2/me. 앱은 profile_complete로 프로필 입력 화면을 띄울지 정한다. */
export type MeResponse = Schema<'MeResponse'>;

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

/** 계약에 있는 「메서드 주소」 하나. 없는 주소를 적으면 타입 검사가 잡는다. */
type Route = {
  [P in keyof paths]: {
    [M in Method]: paths[P][Lowercase<M>] extends { responses: object } ? `${M} ${P}` : never;
  }[Method];
}[keyof paths];
type Operation<R> = R extends `${infer M extends Method} ${infer P extends keyof paths}` ? paths[P][Lowercase<M>] : never;
type Json<T> = T extends { content: { 'application/json': infer Body } } ? Body : never;

/** 계약이 글자(string)나 빠질 수 있는 칸으로 헐겁게 적은 답. 앱이 아는 모양으로 좁혀 본다. */
type Narrowed = {
  'GET /v2/reading/voice-model': VoiceModelFiles;
  'GET /v2/reading/voice/status': CloudVoiceStatus;
  'POST /v2/reading/voice': Filled<Schema<'SynthesizeResponse'>>;
  'GET /v2/reading/scripts/{script_id}/sessions': { sessions: SessionCard[] };
  'POST /v2/reading/scripts/{script_id}/sessions': SessionDetail;
  'GET /v2/reading/sessions/{session_id}': SessionDetail;
  'GET /v2/reading/sessions/{session_id}/pronunciation': PronunciationState;
  'POST /v2/sample-scripts': SampleScript;
  'GET /v2/sample-scripts/{sample_script_id}': SampleScript;
  'POST /v2/sample-scripts/{sample_script_id}/revisions': SampleScript;
  'POST /v2/sample-scripts/{sample_script_id}/restore': SampleScript;
  'POST /v2/sample-scripts/{sample_script_id}/save': Filled<Schema<'SampleScriptSaved'>>;
  'GET /v2/videos': VideoListResponse;
  'GET /v2/videos/{video_id}': Video;
  'POST /v2/videos/{video_id}/purge-file': Video;
  'POST /v2/videos/intents/{intent_id}/complete': Video;
  'POST /v2/practices': Practice;
  'POST /v2/practices/{practice_id}/continue': Practice;
  'POST /v2/practices/{practice_id}/analyze': Practice;
  'GET /v2/practices/{practice_id}': PracticeResponse;
  'GET /v2/practices/{practice_id}/status': PracticeStatus;
  'POST /v2/practices/{practice_id}/cancel': PracticeStatus;
  'GET /v2/practices/{practice_id}/analysis': PracticeAnalysis;
  'GET /v2/practices/{practice_id}/note': PracticeNote;
  'GET /v2/practices/{practice_id}/journal': PracticeJournal;
  'PUT /v2/practices/{practice_id}/journal': PracticeJournal;
  'GET /v2/practices': { groups: PracticeGroupResponse[] };
  'GET /v2/practices/{root_id}/group': PracticeGroupResponse;
  'PATCH /v2/practices/{root_id}/group': PracticeGroupResponse;
  'GET /v2/coach/conversations/{conversation_id}': CoachConversation;
  'POST /v2/coach/conversations/{conversation_id}/continue': CoachTurnResult;
};
type Answer<R> = R extends keyof Narrowed
  ? Narrowed[R]
  : Operation<R> extends { responses: infer S }
    ? [Json<S[keyof S & (200 | 201 | 202)]>] extends [never]
      ? void
      : Json<S[keyof S & (200 | 201 | 202)]>
    : never;

/** 만든 타입은 기본값이 있는 칸도 꼭 있는 칸으로 적는다. 익명은 고르지 않으면 보내지 않는다. */
type Sent<Body> = Body extends { anonymous: boolean } ? Omit<Body, 'anonymous'> & { anonymous?: boolean } : Body;

/** 주소의 `{…}` 마다 id 하나. */
type Ids<R> = R extends `${string}{${string}}${infer Rest}` ? [id: string, ...Ids<Rest>] : [];
type Input<R> = R extends `GET ${string}`
  ? Operation<R> extends { parameters: { query: infer Query } }
    ? [query: Query]
    : Operation<R> extends { parameters: { query?: infer Query } }
      ? [query?: ([NonNullable<Query>] extends [never] ? object : NonNullable<Query>) & { signal?: AbortSignal }]
      : []
  : Operation<R> extends { requestBody?: infer Body }
    ? [Json<NonNullable<Body>>] extends [never]
      ? []
      : [body: Sent<Json<NonNullable<Body>>>]
    : [];

// ─── 공통 요청 ────────────────────────────────────────────────────────────────

type RouteOptions = {
  auth?: boolean;
  timeoutMs?: number;
  /** 요청 번호(X-Request-Id). true 면 부를 때마다 새로 만든다. */
  requestId?: boolean | string;
  /** 본문의 request_id 가 같으면 서버가 같은 결과를 준다 — 연결이 끊기면 요청 계층이 같은 번호로 다시 보낸다. */
  idempotent?: boolean;
  /** 계약에는 본문이 없지만 늘 함께 보내는 본문. */
  body?: object;
};

function queryString(query: object): string {
  const pairs = Object.entries(query).filter(([, value]) => value !== undefined && value !== null && value !== '');
  return pairs.length ? `?${pairs.map(([key, value]) => `${key}=${encodeURIComponent(value)}`).join('&')}` : '';
}

/** 계약의 주소 하나를 부르는 함수를 만든다. 인자는 주소의 `{…}` 차례대로 id, 그다음 본문(GET 이면 질의)이다. */
function route<R extends Route>(target: R, { timeoutMs = 20_000, auth, requestId, idempotent, body }: RouteOptions = {}) {
  const [method, template] = target.split(' ');
  return (...args: [...Ids<R>, ...Input<R>]): Promise<Answer<R>> => {
    const rest: unknown[] = [...args];
    const path = template.replace(/\{\w+\}/g, () => encodeURIComponent(rest.shift() as string));
    if (method === 'GET') {
      const { signal, ...query } = (rest[0] ?? {}) as { signal?: AbortSignal };
      return client.request(path + queryString(query), {}, { auth, timeoutMs, signal });
    }
    const input = (rest[0] ?? body) as { request_id?: string } | undefined;
    if (idempotent) return client.postIdempotent(path, input, { requestId: input?.request_id, timeoutMs });
    const headers = new Headers(input && { 'Content-Type': 'application/json' });
    if (requestId) headers.set('X-Request-Id', requestId === true ? newRequestId() : requestId);
    return client.request(path, { method, headers, body: input && JSON.stringify(input) }, { auth, timeoutMs });
  };
}

/** 탭끼리 같이 쓰는 답이면(key) 받은 것을 메모리에 남긴다(lib/last-reads). */
async function remembered<T>(key: LastReadKey | null, read: Promise<T>): Promise<T> {
  const askedAt = readGeneration();
  const answer = await read;
  return key ? rememberReadIfCurrent(key, answer, askedAt) : answer;
}

/** 켜고 끄는 요청 — 두 번 닿아도 결과가 같다. */
const TOGGLE: RouteOptions = { requestId: true, timeoutMs: 15_000 };

// ─── API ──────────────────────────────────────────────────────────────────────

export const api = {
  /** 서버가 켜 둔 로그인 제공자. 앱은 이 목록으로 로그인 버튼을 그린다. */
  authProviders: route('GET /v2/auth/providers', { auth: false, timeoutMs: 15_000 }),
  /**
   * 제공자가 준 자격 값으로 로그인한다. 응답은 어느 쪽이든 200이고 result로 가른다 —
   * 이미 있는 계정은 토큰을, 처음 온 신원은 가입 토큰과 동의 문서를 받는다.
   */
  login: route('POST /v2/auth/login', { auth: false, timeoutMs: 30_000 }),
  /** 가입 제출. 현재 판 모든 문서의 결정을 담아 통과하면 그 순간 계정이 생기고 토큰을 받는다. */
  signup: (signupToken: string, decisions: SignupDecision[]) =>
    // 가입 화면은 만 14세 줄을 체크해야 제출 버튼이 켜지므로 제출이 곧 확인이다.
    route('POST /v2/auth/signup', { auth: false, timeoutMs: 30_000 })({
      signup_token: signupToken,
      decisions,
      age_confirmed: true,
    }),
  logout: (refreshToken: string) =>
    route('POST /v2/auth/logout', { timeoutMs: 15_000 })({ refresh_token: refreshToken }),

  // 약관 -----------------------------------------------------------------------
  consentDocuments: route('GET /v2/consents/documents', { auth: false, timeoutMs: 60_000 }),
  /** `includeBody: false` 면 문서 본문을 빈 글로 받는다. 판정만 다시 볼 때 쓴다. */
  consentEntry: ({ includeBody = true }: { includeBody?: boolean } = {}) =>
    route('GET /v2/consents/entry', { timeoutMs: 60_000 })(includeBody ? {} : { include_body: false }),
  recordConsent: (documentId: string, action: ConsentDecision) =>
    route('POST /v2/consents', { requestId: true, timeoutMs: 60_000 })({ document_id: documentId, action }),

  /** 앱 첫 화면 공지 포스터(app.poster). 띄울지 마지막 판정은 lib/poster 의 pickPoster 가 한다. */
  getPosters: route('GET /v2/app/posters', { timeoutMs: 10_000 }),
  /** 서버가 내려주는 앱 설정(SOMA-939). 로그인 없이 받는다 — 검사·기본값은 lib/app-config 의 parseAppConfig 가 한다. */
  getAppConfig: route('GET /v2/app/config', { auth: false, timeoutMs: 10_000 }),
  /** 앱 공지사항(SOMA-919). 팝업으로 떠 있는 공지와 끝난 공지를 공지한 날 늦은 순으로 받는다. */
  getNotices: route('GET /v2/app/notices', { timeoutMs: 10_000 }),
  /** 광고 칸 하나에 띄울 것(app.ads, SOMA-876). DIRECT·HOUSE·NETWORK·NONE 중 서버가 고른다. */
  getAdSlot: (slot: string) => route('GET /v2/ads', { timeoutMs: 8_000 })({ slot }),
  /** 무료 코칭 한도 뒤 「광고 보고 1회 더」를 지금 보일까(SOMA-1067). 서버 스위치가 꺼져 있거나 대상이 아니면 false. */
  coachingRewardStatus: route('GET /v2/coaching-rewards', { timeoutMs: 8_000 }),
  /** 광고를 띄울 때 만든 요청 id 로 서버가 1회를 더했는가(SOMA-1067). */
  coachingRewardGranted: route('GET /v2/coaching-rewards/requests/{request_id}', { timeoutMs: 5_000 }),
  /** 직접·자체 광고 노출(한 사람·광고·하루 1회는 서버가 거른다)·클릭 기록. */
  recordAdEvent: (adId: string, slot: string, event: 'impression' | 'click') =>
    route('POST /v2/ads/{ad_id}/events', { timeoutMs: 8_000 })(adId, { slot, event }),

  /** 구독 상태와 Pro 권한. 서버가 결제 기능을 닫아 두었으면 404 billing_unavailable — 앱은 Pro 진입점을 숨긴다. */
  billingMe: route('GET /v2/billing/me', { timeoutMs: 10_000 }),
  /**
   * 스토어 구독 동기화(2단계, RevenueCat). 구매·복원 뒤 부르면 서버가 RevenueCat 에서 이 사람의 상태를 다시 읽어 반영하고
   * me 와 같은 모양을 돌려준다. 여러 번 불러도 결과가 같다(멱등).
   */
  syncStorePurchases: route('POST /v2/billing/store/sync', { body: {} }),
  /** 내 초대 코드와 코드 넣기 가능 여부. 서버가 기능을 닫아 두었으면 404 invite_unavailable — 앱은 초대 칸을 숨긴다. */
  inviteMe: route('GET /v2/invite/me', { timeoutMs: 10_000 }),
  /** 받은 초대 코드 넣기. 거절은 404 invite_code_not_found, 409 own_invite_code·invite_already_redeemed·invite_window_closed. */
  redeemInviteCode: (code: string) => route('POST /v2/invite/redeem', { timeoutMs: 10_000 })({ code }),

  /** 리딩 기기 목소리 모델(fp16 묶음)의 내려받을 임시 주소(SOMA-747). 서버에 없으면 404·503 — 앱은 원본 fp32 로 받는다. */
  getVoiceModel: route('GET /v2/reading/voice-model', { timeoutMs: 10_000 }),
  /**
   * 예시 대본의 미리 만든 상대역 음성(임시 주소). 예시가 아니면 404 reading_example_audio_not_found — 부르는 쪽(example-audio)이
   * 오류를 모두 「예시 아님」으로 본다.
   */
  getExampleAudio: route('GET /v2/reading/scripts/{script_id}/example-audio', { timeoutMs: 10_000 }),
  /** scope 를 주면 서버가 그 대본·회차가 무료 첫 리딩인지도 답한다(SOMA-917). 안 주면 예전과 같다. */
  getCloudVoiceStatus: async (scope?: { scriptId?: string; sessionId?: string }) => {
    const status = await route('GET /v2/reading/voice/status', { timeoutMs: 10_000 })({
      script_id: scope?.scriptId,
      session_id: scope?.sessionId,
      cloud_voice: (await loadCloudVoiceEnabled()) ? undefined : 'off',
    });
    rememberVoiceSet(status.voices);
    return status;
  },
  /** 회차의 대사 줄을 서버 음성으로. 글과 목소리는 서버가 제 대본에서 읽는다. part 는 여러 말로 나눠 읽는 줄의 조각 번호(0부터). */
  synthesizeCloudVoice: ({ sessionId, lineId, part }: { sessionId: string; lineId: string; part: number }) =>
    route('POST /v2/reading/voice', { timeoutMs: 30_000 })({ session_id: sessionId, line_id: lineId, part }),

  /** 내 계정과 프로필. 게이트 밖이라 동의·프로필이 끝나기 전에도 읽힌다. */
  me: route('GET /v2/me', { timeoutMs: 15_000 }),
  /** 프로필 여섯 항목을 한 번에 저장한다. 가입 게이트의 입력 화면과 설정의 수정이 함께 쓴다. */
  saveProfile: route('PUT /v2/me/profile', { timeoutMs: 15_000 }),
  /** 가입 중 만 14세 미만 안내에서 「확인」 — 서버가 계정과 이메일, 신원, 동의 기록을 바로 파기한다. */
  closeUnderageAccount: (birthDate: string) => route('POST /v2/me/under-14', { timeoutMs: 30_000 })({ birth_date: birthDate }),
  /** 프로필 사진을 올릴 주소. 앱이 줄인 JPEG 의 크기를 알린다(영상 업로드와 같은 방식). */
  createProfilePhotoIntent: route('POST /v2/me/photo', { timeoutMs: 30_000 }),
  /** 올리기가 끝났다고 알린다. 서버가 객체를 확인해 프로필 사진으로 바꾸고 옛 사진을 지운다. */
  completeProfilePhoto: route('POST /v2/me/photo/complete', { timeoutMs: 30_000 }),
  /** 프로필 사진을 지운다. 사진이 없어도 204다(멱등). */
  deleteProfilePhoto: route('DELETE /v2/me/photo', { timeoutMs: 15_000 }),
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
  deleteMe: route('DELETE /v2/me', { timeoutMs: 30_000 }),

  /** 한 번도 편집하지 않았어도 빈 모양으로 200 이다. 배열은 저장된 순서다. */
  portfolio: route('GET /v2/portfolio'),
  /** 소개글 저장. null 이나 빈 글로 지운다. 2,000자까지. */
  savePortfolioIntro: (intro: string | null) => route('PUT /v2/portfolio/intro')({ intro }),
  /** 경력 추가. 맨 끝에 붙는다. 쉰한 번째는 422 portfolio_credit_limit_exceeded. */
  createPortfolioCredit: route('POST /v2/portfolio/credits'),
  /** 경력 수정. 보낸 항목만 바꾼다. */
  updatePortfolioCredit: route('PATCH /v2/portfolio/credits/{credit_id}'),
  /** 경력 삭제. 이미 지운 것을 다시 지우면 404 다. */
  deletePortfolioCredit: route('DELETE /v2/portfolio/credits/{credit_id}', { timeoutMs: 15_000 }),
  /** 경력 순서 바꾸기. 지금 있는 id 를 원하는 순서로 전부 보낸다(다르면 422 order_mismatch). */
  reorderPortfolioCredits: route('PUT /v2/portfolio/credits/order'),
  /** 포트폴리오 사진을 올릴 주소. 열한 번째는 422 portfolio_photo_limit_exceeded. */
  createPortfolioPhotoIntent: route('POST /v2/portfolio/photos', { timeoutMs: 30_000 }),
  /** 올리기가 끝났다고 알린다. 서버가 객체를 확인하고 목록 맨 끝에 붙인다. */
  completePortfolioPhoto: route('POST /v2/portfolio/photos/{photo_id}/complete', { timeoutMs: 30_000 }),
  deletePortfolioPhoto: route('DELETE /v2/portfolio/photos/{photo_id}', { timeoutMs: 15_000 }),
  reorderPortfolioPhotos: route('PUT /v2/portfolio/photos/order'),
  /**
   * 공유 링크 켜기·끄기. 처음 켤 때 난수 slug 가 생기고, 꺼도 slug 는 남아 다시 켜면 같은
   * 주소가 열린다. 주소는 응답의 url 을 그대로 쓴다.
   */
  setPortfolioShare: (enabled: boolean) => route('PUT /v2/portfolio/share')({ enabled }),

  /** 내 대본 목록(최근 고친 순). q 는 제목·배역 이름만 찾는다 — 대사 본문은 찾지 않는다. */
  listReadingScripts: (q?: string) => {
    const read = route('GET /v2/reading/scripts')({ q }).then((r) => ({
      ...r,
      scripts: r.scripts.map((s) => ({ ...s, title: scriptTitle(s.title) })),
    }));
    // 검색 없는 전체 목록만 탭끼리 같이 쓴다.
    return remembered(q ? null : 'readingScripts', read);
  },
  /**
   * 대본 원본 파일을 올릴 자리. 50,000,000바이트 초과 422 script_file_too_large, 받지 않는 확장자 422
   * script_file_unreadable, 동의 없음 403 script_split_consent_required.
   */
  createScriptUpload: route('POST /v2/reading/uploads'),
  /** 올린 파일에서 서버가 글자를 뽑는다(다시 불러도 204). 못 뽑으면 422 script_file_unreadable, 100,000자 초과 script_too_long. */
  completeScriptUpload: route('POST /v2/reading/uploads/{upload_id}/complete', { timeoutMs: 60_000 }),
  /**
   * 서버 나누기 접수. 다시 보내지 않는다 — 하루 한도 429 를 기다려 다시 보내면 알림이 늦고, 끊긴 뒤 [다음]을 다시
   * 누르면 서버가 같은 글의 진행 중 작업을 돌려준다.
   */
  importScript: route('POST /v2/reading/imports'),
  /** 예시 대본 목록(서버가 미리 나눠 둔 것). 로그인·게스트 모두. 화면은 실패하면 내장 예시로 대신한다. */
  listReadingExamples: route('GET /v2/reading/examples', { timeoutMs: 10_000 }),
  /**
   * 예시를 내 대본으로 복사한다(나누기·동의·하루 한도 없음). 처음이면 201, 같은 예시를 이미 들고 있으면 그 대본(200).
   * 대본 수 한도는 422 script_limit, 없는·꺼진 예시는 404 reading_example_not_found. 같은 request_id 재전송은 같은 대본.
   */
  startReadingExample: route('POST /v2/reading/examples/{example_id}/start', { idempotent: true }),
  /**
   * 감정·상황·방향으로 생성 대본을 만든다. 모델이 1분 대본에 수십 초를 쓰므로 오래 기다린다. 자동 재전송은 하지 않는다 —
   * 같은 request_id 가 아직 만드는 중이면 409 sample_script_in_progress 다.
   */
  createSampleScript: route('POST /v2/sample-scripts', { timeoutMs: 150_000 }),
  getSampleScript: route('GET /v2/sample-scripts/{sample_script_id}'),
  /** 성공한 수정만 무료 3회. 실패하면 원본·횟수 그대로(502 sample_script_revision_failed). */
  reviseSampleScript: route('POST /v2/sample-scripts/{sample_script_id}/revisions', { timeoutMs: 150_000 }),
  restoreSampleScript: (id: string, version: number) =>
    route('POST /v2/sample-scripts/{sample_script_id}/restore')(id, { version }),
  /** 확정 — 「내 대본」(리딩)에 저장한다. 다시 불러도 같은 대본이다. */
  saveSampleScript: route('POST /v2/sample-scripts/{sample_script_id}/save'),
  getScriptImport: route('GET /v2/reading/imports/{import_id}', { timeoutMs: 10_000 }),
  /**
   * 옛 대본 옮기기의 저장(기기가 나눈 줄을 그대로). 같은 request_id·같은 본문이면 먼저 만든 대본을 돌려주고(200),
   * 다른 본문이면 422 request_fingerprint_mismatch. 연결이 끊기면 요청 계층이 같은 id 로 다시 보낸다.
   */
  createReadingScript: route('POST /v2/reading/scripts', { idempotent: true, timeoutMs: 60_000 }),
  /** 없는 것과 남의 것은 같은 404 다. */
  getReadingScript: route('GET /v2/reading/scripts/{script_id}'),
  /** 제목·배역 이름·목소리만 고친다(줄은 updateReadingScriptLine). 빈 이름·겹치는 이름은 422 invalid_characters. */
  updateReadingScript: route('PATCH /v2/reading/scripts/{script_id}'),
  /**
   * 줄 하나의 종류·배역·글을 고친다(SOMA-669). 줄 id 는 그대로라 회차·녹음·외운 줄이 이어진다. 대사인데 배역이 없거나
   * 지문에 배역이면 422 invalid_line, 없는 줄은 404 line_not_found. 고친 대본 전체가 온다.
   */
  updateReadingScriptLine: route('PATCH /v2/reading/scripts/{script_id}/lines/{line_id}'),
  /**
   * 줄 하나를 지운다(SOMA-785). 그 줄을 가리키던 회차 위치는 구간 안의 가까운 대사로 옮기고 그 줄의 녹음·외운 줄은 함께
   * 지워진다. 그 줄 하나뿐인 회차 구간이 있으면 422 empty_range, 대본의 마지막 줄이면 422 invalid_line. 고친 대본 전체가 온다.
   */
  deleteReadingScriptLine: route('DELETE /v2/reading/scripts/{script_id}/lines/{line_id}'),
  /** 줄 하나를 둘로 나눈다(SOMA-785). 앞 글은 그 줄 id 에 남고 뒤 글은 바로 뒤 새 줄이 된다. 고친 대본 전체가 온다. */
  splitReadingScriptLine: route('POST /v2/reading/scripts/{script_id}/lines/{line_id}/split'),
  /** 고른 줄 바로 아래에 새 줄을 넣는다(SOMA-816). 기존 줄 id 는 그대로다. 고친 대본 전체가 온다. */
  insertReadingScriptLineAfter: route('POST /v2/reading/scripts/{script_id}/lines/{line_id}/insert-after'),
  /** 배역·줄·회차·녹음(객체 포함)·암기 상태가 함께 지워지고 되돌릴 수 없다. */
  deleteReadingScript: route('DELETE /v2/reading/scripts/{script_id}'),
  /**
   * 회차 시작(reading.session). 같은 대본의 진행 중 회차는 그대로 두고 새 회차를 만든다.
   * 같은 request_id 는 같은 회차 하나. 내 배역 없음·남의 배역 422 invalid_characters, 구간 안 내
   * 대사 없음·순서 뒤집힘 422 empty_range.
   */
  startReadingSession: route('POST /v2/reading/scripts/{script_id}/sessions', { idempotent: true, timeoutMs: 30_000 }),
  /** 그 대본의 회차 목록(최근순). */
  listReadingSessions: (scriptId: string) =>
    remembered(`readingSessions:${scriptId}`, route('GET /v2/reading/scripts/{script_id}/sessions')(scriptId)),
  getReadingSession: route('GET /v2/reading/sessions/{session_id}'),
  /**
   * 진행 저장. 서버는 progress_seq 가 저장값보다 큰 요청만 반영하고 작거나 같으면 무시하고 현재 값을 200 으로
   * 돌려준다. completed 회차는 409 session_closed, 구간 밖·지문 줄은 422 invalid_line.
   */
  saveReadingProgress: route('PATCH /v2/reading/sessions/{session_id}/progress', { timeoutMs: 15_000 }),
  /** 회차와 그 녹음(파일 포함)을 지운다. 암기 상태는 남는다. 없는 것·남의 것은 404. */
  deleteReadingSession: route('DELETE /v2/reading/sessions/{session_id}'),
  /**
   * 내 대사 한 줄의 녹음을 multipart 한 요청으로 올린다(reading.recording). 같은 request_id 는 같은 결과(멱등),
   * 더 큰 attempt_no 만 같은 줄의 이전 녹음을 대체하고 작은 번호는 200 현재 값이다. 서버가 m4a 가 아니면 변환해
   * 저장하고, 변환 실패는 503 audio_conversion_failed 로 답한다(같은 request_id 로 재시도). 한도는 422
   * recording_too_long·recording_empty·recording_quota, 구간 밖·상대역·지문 줄은 422 invalid_line, 지워진 회차는 404.
   * 회차의 진행 상태와 분리돼 completed 회차에도 받는다.
   */
  uploadReadingRecording: (
    sessionId: string,
    input: Pick<Schema<'ReadingSessionRecording'>, 'line_id' | 'attempt_no' | 'duration_ms' | 'transcript' | 'transcript_source'> & {
      request_id: string;
      audio: { name: string; type: string; bytes: () => Promise<Uint8Array> };
    },
  ) => {
    const form = new FormData();
    for (const key of ['request_id', 'line_id', 'attempt_no', 'duration_ms', 'transcript_source', 'transcript'] as const) {
      if (input[key] !== null) form.append(key, String(input[key]));
    }
    // 전역 fetch(SDK 56 부터 expo/fetch)는 파일 파트를 bytes() 로 읽고 name·type 을 파일 이름과 Content-Type 으로 쓴다.
    // RN fetch 의 {uri} 파트는 읽지 못한다("Unsupported FormDataPart implementation"). 본문 Content-Type 은 경계와 함께 fetch 가 붙인다.
    form.append('audio', input.audio as unknown as Blob);
    return client.request<Schema<'ReadingSessionRecording'>>(
      `/v2/reading/sessions/${encodeURIComponent(sessionId)}/recordings`,
      { method: 'POST', headers: { 'X-Request-Id': input.request_id }, body: form },
      { timeoutMs: 120_000 },
    );
  },
  /** 줄 하나의 암기 상태. 그 대본의 대사 줄이면 배역과 무관하게 받고, 지문·장면 줄은 422 invalid_line. */
  setLineMemorization: (lineId: string, status: MemorizationStatus) =>
    route('PUT /v2/reading/lines/{line_id}/memorization', { timeoutMs: 15_000 })(lineId, { status }),

  /**
   * 웹이 보여 준 여섯 자리 코드로 게스트의 자료를 이 회원으로 옮긴다. 기억이 둘 다 있는데
   * memory_choice 가 없으면 409 memory_choice_required — 아무것도 옮기지 않고 코드도 살아 있다.
   */
  transferGuestData: route('POST /v2/guest-transfers', { timeoutMs: 60_000 }),

  /** 알림 토글 셋. 프로필에 저장돼 폰을 바꿔도 유지된다. 가입 직후에는 셋 다 켜져 있다. */
  notificationSettings: route('GET /v2/me/notification-settings', { timeoutMs: 15_000 }),
  /**
   * 바꿀 토글만 보낸다. 응답은 토글 셋 전체다. 푸시 토글 둘이 다 꺼지면 서버가 그 회원의
   * 푸시 토큰을 전부 지운다.
   */
  updateNotificationSettings: route('PATCH /v2/me/notification-settings', { timeoutMs: 15_000 }),

  /**
   * 이 기기에서 새로 가입한 계정의 유입 광고(Airbridge 설치 귀속)를 적는다(SOMA-588). 계정마다 처음 온 값만
   * 남고 다시 보내도 204 다. 보내는 때는 lib/signup-attribution.ts 가 정한다.
   */
  recordSignupAttribution: route('PUT /v2/me/signup-attribution', { timeoutMs: 15_000 }),
  /**
   * 서버가 Airbridge 에서 설치 귀속을 다시 가져오도록 기기 ID 를 한 번 넘긴다(SOMA-643). 서버가 귀속을 적거나 24시간이
   * 지나면 지운다. 다시 보내도 204 다. 보내는 때는 lib/airbridge-device.ts 가 정한다.
   */
  recordAirbridgeDevice: route('PUT /v2/me/airbridge-device', { timeoutMs: 15_000 }),
  /**
   * 가입 직후 답한 "처음 어디서 알게 됐어요?"를 적는다(SOMA-649). 계정마다 처음 답만 남고 다시 보내도 204 다.
   * source=null 은 건너뜀이다. 보내는 때는 가입 게이트(app/profile-name.tsx)가 정한다.
   */
  recordDiscoveryAnswer: route('PUT /v2/me/discovery', { timeoutMs: 15_000 }),
  /**
   * 이 단말의 Expo push token 을 내 것으로 등록. 서버가 토큰 기준 upsert 라 멱등하다.
   * 보호 기능이라 동의와 프로필이 끝난 뒤에만 받는다(그 전에는 403).
   */
  registerPushToken: (token: string, platform: 'ios' | 'android') =>
    route('POST /v2/push-tokens', { timeoutMs: 15_000 })({ token, platform }),
  /**
   * 이 단말의 토큰을 지운다. 없어도 204 — 멱등하다. **로그인 없이 보낸다** — 푸시 토큰을 갖고
   * 있다는 것이 본인 확인이다. 그래서 로그아웃 때 실패한 삭제를 다음 실행 때(기기에 액세스
   * 토큰이 없어도) 다시 보낼 수 있다.
   */
  unregisterPushToken: (token: string) =>
    route('DELETE /v2/push-tokens', { auth: false, timeoutMs: 15_000 })({ token }),
  /**
   * 푸시를 눌러 앱을 연 것을 남긴다(측정). 204. 동의가 남은 회원도 받는다. 게스트는 403.
   * 부르는 쪽(lib/push-open)이 기다리지 않고 실패를 삼킨다.
   */
  recordPushOpen: route('POST /v2/push-opens', { timeoutMs: 15_000 }),

  /**
   * 코치가 나에 대해 기억하는 것 전부. 빈 칸은 행이 없어 오지 않는다.
   */
  actorMemory: route('GET /v2/me/memory', { timeoutMs: 15_000 }),
  /**
   * 한 칸을 고친다. 배우가 고친 칸은 이후 코치가 덮어쓰지 않는다.
   */
  saveActorMemory: (field: MemoryField, value: string) =>
    route('PUT /v2/me/memory/{field}', { timeoutMs: 15_000 })(field, { value }),
  /** 한 칸을 지운다. 없는 칸을 지워도 성공이다. */
  deleteActorMemory: route('DELETE /v2/me/memory/{field}', { timeoutMs: 15_000 }),
  /** 기억을 통째로 지운다. */
  deleteAllActorMemory: route('DELETE /v2/me/memory', { timeoutMs: 15_000 }),

  /**
   * 올릴 자리 받기(practice.record). 예약 장부가 request_id 를 보존해 재전송이 같은 자리를 돌려준다.
   * 100MiB·5분 초과는 422 video_too_large·video_too_long, 총량 초과는 422 video_quota.
   */
  createVideoIntent: route('POST /v2/videos/intents', { idempotent: true, timeoutMs: 30_000 }),
  /**
   * 마무리 — videos 행(보관함 저장)을 만든다. 같은 request_id 의 재전송은 같은 영상이고, 자리가 만료됐으면(30분)
   * 422 upload_expired 라 처음부터 다시 올린다. 실제 바이트가 메타와 다르면 실패한다.
   */
  completeVideoIntent: (intentId: string, requestId: string, { faceMosaic }: { faceMosaic?: boolean } = {}) =>
    // 얼굴 가리기를 켰으면 서버가 첫 질문용 미리 올리기(원본을 AI에 먼저 올림)를 하지 않는다.
    route('POST /v2/videos/intents/{intent_id}/complete', { requestId, timeoutMs: 30_000 })(
      intentId,
      faceMosaic ? { face_mosaic: true } : {},
    ),
  /** 내 영상, 최신 저장순. 예시 영상은 섞지 않는다. filter 는 all·recent7·favorite. */
  listVideos: (filter: VideoFilter = 'all', cursor?: string) => route('GET /v2/videos')({ filter, cursor }),
  /** 상세 — 서명 재생 주소(10분, 만료 시 재조회)와 사용처. 없는 것·남의 것은 404. */
  getVideo: route('GET /v2/videos/{video_id}'),
  /** 아무 데도 쓰지 않은 영상을 통째로 지운다. 회차나 참여작이 쓰면 422 video_in_use. */
  deleteVideo: route('DELETE /v2/videos/{video_id}'),
  /** 참조가 있는 영상의 파일만 파기 — 회차·참여작 기록은 남고 재생만 막히며 총량에서 빠진다. */
  purgeVideoFile: route('POST /v2/videos/{video_id}/purge-file', { body: {} }),

  /** presigned URL PUT. UploadTask를 노출해 화면 operation이 native 취소할 수 있게 한다. */
  startUploadToUrl: (
    uploadUrl: string,
    fileUri: string,
    mimeType: string,
    /** 서버가 함께 준 PUT 머리(게시판 사진의 upload_headers 등). Content-Type 은 mimeType 이 기본이다. */
    extraHeaders: Record<string, string> = {},
  ) => {
    const task = createUploadTask(uploadUrl, fileUri, {
      httpMethod: 'PUT',
      uploadType: FileSystemUploadType.BINARY_CONTENT,
      headers: { 'Content-Type': mimeType, ...extraHeaders },
    });
    const upload = async (): Promise<{ kind: 'uploaded' | 'cancelled' }> => {
      const response = await task.uploadAsync();
      // 네이티브가 결과 없이 끝내면 취소된 것이다.
      if (!response) return { kind: 'cancelled' };
      if (response.status < 200 || response.status >= 300) throw new ApiError(response.status, translate('errors.uploadFail'));
      return { kind: 'uploaded' };
    };
    return { result: upload() };
  },

  /**
   * 새 연습을 시작한다(practice.start). 보관함에서 확정된 영상으로만 되고, 회차 하나와 분석 작업
   * 하나가 한 트랜잭션으로 생긴다. 같은 request_id 의 재전송은 같은 회차이고, 같은 id 에 다른
   * 본문이면 422 request_fingerprint_mismatch 다. 확정 전 영상은 422 video_not_ready.
   */
  createPractice: route('POST /v2/practices', { idempotent: true, timeoutMs: 30_000 }),
  /**
   * 같은 묶음의 다음 회차를 만든다(practice.resume). video_id 를 빼면 그 회차의 영상을 그대로
   * 쓰고(A1.2), 실으면 새 영상이다(A8.1). 묶음에 닫히지 않은 회차가 있으면 409
   * practice_in_progress 이고 본문은 코드뿐이라 회차 id 는 묶음 조회에서 얻는다.
   */
  continuePractice: route('POST /v2/practices/{practice_id}/continue', { idempotent: true, timeoutMs: 30_000 }),
  /**
   * 연습한 날과 그날의 종류별 횟수(한국 시간, 오래된 순, SOMA-1003). 「연습 1회」 기준으로 서버가 센다 — 홈의 연속일·주간 원과
   * 프로필의 이번 달 연습이 이것 하나로 센다.
   */
  practiceDays: () => remembered('practiceDays', route('GET /v2/practices/days', { timeoutMs: 60_000 })()),
  /** 묶음 목록. 진행 중 회차 id 가 있으면 그 회차로 복귀시킨다. */
  listPracticeGroups: (filter: PracticeGroupFilter = 'all') =>
    // 전체 묶음은 홈·코칭·커뮤니티·프로필이 같이 쓴다.
    remembered(
      filter === 'all' ? 'practiceGroups' : null,
      route('GET /v2/practices')({ filter }).then((r) => ({ groups: r.groups.map(practiceGroupFromResponse) })),
    ),
  getPractice: async (practiceId: string, options?: { signal?: AbortSignal }): Promise<PracticeDetail> => {
    const practice = await route('GET /v2/practices/{practice_id}')(practiceId, options);
    return {
      ...practice,
      scene: { situation: practice.situation, character: practice.character, goal: practice.goal },
      blockage: { category: practice.blockage_category, detail: practice.blockage_detail, note: practice.blockage_note },
    };
  },
  /** 묶음 하나(A1.2). 목록의 한 묶음과 같은 모양이고 숨긴 묶음도 준다. 없거나 남의 것이면 404 practice_not_found. */
  getPracticeGroup: (rootId: string) => route('GET /v2/practices/{root_id}/group')(rootId).then(practiceGroupFromResponse),
  /** 묶음 속성(즐겨찾기·숨김·제목). 숨김은 묶음 전체이고 노트·대화·기억은 지우지 않는다. */
  patchPracticeGroup: (rootId: string, patch: GroupPatch) =>
    route('PATCH /v2/practices/{root_id}/group')(rootId, patch).then(practiceGroupFromResponse),
  /**
   * 묶음 영구 삭제 — 묶음·노트·코치 대화·영상이 모든 목록에서 사라지고 되돌릴 수 없다.
   * 내 것이 아니거나 이미 지워졌으면 404 practice_not_found 인데, 지우려던 결과와 같으니 성공으로 본다.
   */
  deletePracticeGroup: (rootId: string) =>
    route('DELETE /v2/practices/{root_id}/group')(rootId).catch((e) => {
      if (!(e instanceof ApiError && e.status === 404)) throw e;
    }),
  /** 회차 진행 상태(A10 폴링). 작업 상태와 분석 결과 상태는 다른 것이다. */
  getPracticeStatus: route('GET /v2/practices/{practice_id}/status'),
  /** 분석 공개 요약(practice.analyze). 코치 화면 위 「AI가 본 장면」 한 줄이 읽는다. 분석이 없으면 404 analysis_not_found. */
  getPracticeAnalysis: route('GET /v2/practices/{practice_id}/analysis'),
  /** "그만두기" — 작업을 failed/cancelled 로 끝낸다. 연습을 숨기지 않는다. */
  cancelPractice: route('POST /v2/practices/{practice_id}/cancel', { requestId: true, body: {} }),
  /**
   * 실패한 회차를 명시적으로 다시 시도한다 — 새 작업이 생기고 stage 가 analyzing 으로 돌아간다.
   * 다른 진행 중 회차가 있으면 409 practice_in_progress.
   */
  retryPracticeAnalysis: (practiceId: string, { requestId = newRequestId() }: { requestId?: string } = {}) =>
    route('POST /v2/practices/{practice_id}/analyze', { idempotent: true, timeoutMs: 30_000 })(practiceId, { request_id: requestId }),

  /**
   * 회차의 대화를 시작한다. 회차에 대화는 하나이고, 열린 대화가 있으면 같은 대화를 돌려준다.
   * 같은 request_id 재전송은 같은 대화다. 분석이 끝나지 않았으면 409 analysis_not_ready.
   */
  startConversation: (practiceId: string, requestId: string, stream?: CoachStreamCallbacks) =>
    client.postIdempotentStream<CoachTurnResult>(
      '/v2/coach/start/stream',
      '/v2/coach/start',
      { practice_id: practiceId, request_id: requestId },
      { requestId, timeoutMs: 120_000, ...stream },
    ),
  /**
   * 답을 보낸다. revision 이 어긋나면 409 conversation_conflict 라 화면은 입력을 보존하고
   * 최신 대화를 다시 읽는다. 닫힌 대화면 409 conversation_closed.
   */
  replyToCoach: (body: CoachReplyBody, stream?: CoachStreamCallbacks) =>
    client.postIdempotentStream<CoachTurnResult>('/v2/coach/reply/stream', '/v2/coach/reply', body, {
      requestId: body.request_id,
      timeoutMs: 120_000,
      ...stream,
    }),
  /**
   * 정리까지 마친 대화를 같은 대화로 다시 연다(SOMA-782 「대화 이어하기」). 새 회차·새 대화가 아니라 새 코칭으로 세지 않는다.
   * 이미 열려 있으면 그대로 돌려준다. 409: conversation_conflict(다시 읽기) · conversation_limit_reached(응답 상한 가까움) ·
   * conversation_not_resumable(옛 갈래 등 이어 갈 수 없음).
   */
  continueConversation: (conversationId: string, revision: number | null) =>
    route('POST /v2/coach/conversations/{conversation_id}/continue')(conversationId, { revision }),
  /** 충돌 뒤 다시 읽기·앱 재시작 때 쓰는 대화 조회. */
  getConversation: route('GET /v2/coach/conversations/{conversation_id}'),

  /** 회차의 노트. 없으면 404(대화가 짧아 노트를 만들지 않은 회차). */
  getPracticeNote: route('GET /v2/practices/{practice_id}/note'),
  /** 리딩 발음 보고서(SOMA-606, 실험). Pro 가 아니면 404 pronunciation_not_available. 처음 물으면 서버가 채점을 줄 세운다. */
  getPronunciationReport: route('GET /v2/reading/sessions/{session_id}/pronunciation', { timeoutMs: 15_000 }),
  /** 리딩 녹음으로 바로 코칭(SOMA-791) 가능 여부. 스위치 꺼짐·없는 회차는 404 — 호출한 쪽이 카드를 숨긴다. */
  getReadingVoiceCoaching: route('GET /v2/reading/sessions/{session_id}/voice-coaching', { timeoutMs: 10_000 }),
  /** 리딩 평가(reading.session, SOMA-661) — 리딩 회차 하나에 사람 하나, 다시 보내면 덮어쓴다. */
  putReadingSessionRating: route('PUT /v2/reading/sessions/{session_id}/rating', { timeoutMs: 15_000 }),
  /** 그 회차의 배우 일지. 없으면 404 journal_not_found. */
  getPracticeJournal: route('GET /v2/practices/{practice_id}/journal'),
  /** 고친 일지 저장 — 배우 답 전체와 자동 칸 전체를 보낸다. */
  updatePracticeJournal: route('PUT /v2/practices/{practice_id}/journal'),
  /**
   * 노트 평가. 노트 하나에 한 행이고 다시 보내면 덮어쓴다(comment 를 빼면 한 줄도 비운다). 같은 request_id·같은
   * 본문의 재전송은 같은 답이다. 없는·남의·노트 없는 회차는 404 note_not_found.
   */
  putNoteRating: route('PUT /v2/practices/{practice_id}/note/rating', { timeoutMs: 15_000 }),

  /**
   * 대사 목록. 탭은 인기·최신·종료·내 챌린지이고 q 는 2자 이상일 때만 보낸다(대사·작품·참여작
   * 작성자 이름만 찾는다). 오늘의 챌린지는 featured 로 따로 온다(인기·최신 탭에서만 고정).
   * 게스트는 403 member_only.
   */
  listChallenges: ({ tab, q, cursor }: { tab: ChallengeTab; q?: string; cursor?: string } = { tab: 'popular' }) => {
    // 첫 장(검색·이어 받기 아님)의 인기·끝난 목록만 남긴다 — 커뮤니티 탭을 처음 열 때 바로 그린다.
    const key = q || cursor ? null : tab === 'popular' ? 'challengesPopular' : tab === 'ended' ? 'challengesEnded' : null;
    return remembered(key, route('GET /v2/challenges')({ tab, q, cursor }));
  },
  /** 대사 상세 + 집계. review·hidden·deleted 챌린지는 남의 눈에 404 다. */
  getChallenge: route('GET /v2/challenges/{id}'),
  /**
   * 대사 등록(A16.2). 같은 request_id 재전송은 같은 챌린지이고, 같은 대사로 진행 중 챌린지가
   * 있으면 422 duplicate_challenge, 하루 3개를 넘기면 429 daily_challenge_limit 다.
   */
  createChallenge: route('POST /v2/challenges', { idempotent: true, timeoutMs: 30_000 }),
  /** 참여작이 없는 자기 챌린지만 지울 수 있다(422 challenge_has_entries). */
  deleteChallenge: route('DELETE /v2/challenges/{id}'),
  /**
   * 참여작 목록(A17 랭킹·A15 피드). 좋아요순은 처음 조회한 순서를 10분 고정하고, 정렬 기준이
   * 바뀌면 410 cursor_expired 라 새로 조회한다.
   */
  listChallengeEntries: (
    challengeId: string,
    { sort, cursor, fromEntry }: { sort: EntrySort; cursor?: string; fromEntry?: string } = { sort: 'likes' },
  ) => route('GET /v2/challenges/{id}/entries')(challengeId, { sort, cursor, from_entry: fromEntry }),
  /**
   * 챌린지 참여(A18.1·A18.2). 영상은 파일이 남아 있는 확정된 본인 영상이어야 하고 60초 이내다.
   * 같은 요청 id 재전송은 같은 참여작이고, 같은 영상으로 같은 챌린지에 또 올리면 422
   * duplicate_entry, 종료된 챌린지면 422 challenge_closed 다.
   */
  createEntry: route('POST /v2/challenges/{id}/entries', { idempotent: true, timeoutMs: 30_000 }),
  /** 캡션·공개 범위 고치기. 작성자만 되고 신고 숨김·종료 뒤 공개 전환은 422 다. */
  updateEntry: route('PATCH /v2/entries/{id}'),
  /** 참여작만 지운다 — 영상은 보관함에 남는다. */
  deleteEntry: route('DELETE /v2/entries/{id}'),
  /**
   * 조회수 사건. 3초 이상 재생된 사건마다 한 번 보내고 같은 event_id 는 한 번만 반영된다.
   * 실패해도 재생을 막지 않으므로 화면은 결과를 기다리지 않는다.
   */
  recordEntryView: (entryId: string, eventId: string) =>
    route('POST /v2/entries/{id}/views', { timeoutMs: 10_000 })(entryId, { event_id: eventId }),
  /**
   * 좋아요 켜기·끄기. 멱등이라 두 번 켜도 하나이고 없는 것을 꺼도 200 이다. 자기 참여작은
   * 422 self_like, 비공개·삭제·숨김·차단 관계는 404 다.
   */
  likeEntry: (entryId: string, liked: boolean) =>
    route(liked ? 'PUT /v2/entries/{id}/like' : 'DELETE /v2/entries/{id}/like', TOGGLE)(entryId),
  /** 저장(개인 북마크) 켜기·끄기. 자기 참여작은 422 self_save 이고 알림을 만들지 않는다. */
  saveEntry: (entryId: string, saved: boolean) =>
    route(saved ? 'PUT /v2/entries/{id}/save' : 'DELETE /v2/entries/{id}/save', TOGGLE)(entryId),
  /** 공유 링크가 가리키는 참여작 하나. 볼 수 없으면 404 다(개인 노출 조건). */
  getEntry: route('GET /v2/entries/{id}'),
  /**
   * 내 참여작에 공유 프레임을 씌운 영상(SOMA-1156). 만드는 중이면 rendering(202)이라 같은 요청을 다시 보낸다.
   * 실패는 failed 로 한 번 오고 다음 요청이 다시 만든다. 남의 것은 404 다.
   */
  requestShareFrame: (entryId: string, frame: Exclude<ShareFrame, 'none'>) =>
    route('POST /v2/entries/{id}/share-frames')(entryId, { frame }),
  /** 공유 프레임 미리보기 그림 주소(서버 영상과 같은 틀). none 은 틀 없이 장면만이다. */
  getShareFramePreview: (entryId: string, frame: ShareFrame) =>
    route('GET /v2/entries/{id}/share-frames/{frame}/preview', { timeoutMs: 30_000 })(entryId, frame),
  /** 댓글 목록 — 최신순 20개씩. 차단·숨김은 서버가 거른다(내 숨김 댓글은 "확인 중"으로 온다). */
  listComments: (entryId: string, cursor?: string) => route('GET /v2/entries/{id}/comments')(entryId, { cursor }),
  /** 댓글 쓰기. 같은 요청 id 재전송은 같은 댓글이고 하루 100개를 넘기면 429 다. */
  createComment: route('POST /v2/entries/{id}/comments', { idempotent: true }),
  /** 본인 댓글만 지운다(남의 댓글은 404). 본문은 파기되고 목록에서 빠진다. */
  deleteComment: route('DELETE /v2/comments/{id}', { timeoutMs: 15_000 }),

  /** 참여작·댓글·챌린지 신고. 본인 것은 422 self_report, 볼 수 없는 대상은 404 다. */
  createReport: route('POST /v2/reports', { idempotent: true }),
  /**
   * 앱 안 의견 보내기(SOMA-953). 웹 문의 접수(POST /v2/support/inquiries)에 category 'feedback' 으로 보낸다.
   * 한 IP 10분 5건을 넘으면 429 다.
   */
  sendFeedback: ({ category = 'feedback', email, body }: { email: string; body: string; category?: SupportCategory }) =>
    route('POST /v2/support/inquiries', { timeoutMs: 15_000 })({ category, email, body }),
  /** 사람 차단 켜기·끄기. 멱등이고 자기 자신은 422 self_block 이다. 상대에게 알리지 않는다. */
  blockUser: (userId: string, blocked: boolean) =>
    route(blocked ? 'PUT /v2/me/blocks/{user_id}' : 'DELETE /v2/me/blocks/{user_id}', TOGGLE)(userId),
  listBlocks: route('GET /v2/me/blocks'),

  /** 내 영상으로 질문 칸에 요청 글을 올린다. 404 video_not_found·422 video_not_ready(영상 없음·파기), 422 community_contact_info. */
  createFeedbackRequest: route('POST /v2/community/feedback-requests'),
  /** 요청 글의 영상 상태와 짧은 재생 주소(10분). 볼 때마다 새로 받는다. */
  communityFeedbackVideo: route('GET /v2/community/posts/{post_id}/feedback-video'),
  /** 글쓴이가 영상 공개를 철회한다. 글·댓글은 남고 영상만 막힌다. */
  withdrawFeedbackVideo: route('DELETE /v2/community/posts/{post_id}/feedback-video', { timeoutMs: 15_000 }),

  /** 분류 목록. 화면은 서버가 준 분류를 그대로 칩으로 그린다. */
  communityCategories: route('GET /v2/community/categories', { timeoutMs: 15_000 }),
  /** 글 목록 — 최신순 커서. `category` 가 비면 전체다. 차단한 사람의 글은 서버가 뺀다. */
  communityPosts: ({
    category,
    challengeId,
    recruiting,
    cursor,
    limit,
  }: { category?: string; challengeId?: string; recruiting?: boolean; cursor?: string | null; limit?: number } = {}) =>
    route('GET /v2/community/posts')({
      category,
      // 한 대사(챌린지)에 묶인 글만 본다(SOMA-1308). 문구가 아니라 챌린지 id 로 거른다.
      challenge_id: challengeId,
      // 모집 중인 연습 파트너 모집 글만(SOMA-1309). 마감한 글·일반 글은 서버가 뺀다.
      recruiting: recruiting || undefined,
      cursor,
      // 비우면 서버 기본 쪽 크기(20). 홈은 인기 글을 고르려고 조금 더 받는다(lib/home-board).
      limit,
    }),
  communityPost: route('GET /v2/community/posts/{post_id}'),
  /**
   * 게시판 사진 올릴 주소. 받은 upload_url 로 upload_headers 를 붙여 PUT 한 뒤 completeCommunityImage 로 끝을 알린다
   * (포트폴리오 사진과 같은 순서).
   */
  createCommunityImageIntent: route('POST /v2/community/images', { timeoutMs: 30_000 }),
  /** 사진 올리기가 끝났다고 알린다. 서버가 객체를 확인해야 글에 붙일 수 있다. */
  completeCommunityImage: route('POST /v2/community/images/{image_id}/complete', { timeoutMs: 30_000 }),
  /**
   * 글 올리기. 제목·내용에 전화번호·메신저 ID 가 있으면 422 community_contact_info, 사진이 6장 이상이면 400 too_many_images,
   * 남의·안 끝난 사진 id 면 400 invalid_image 다.
   */
  createCommunityPost: route('POST /v2/community/posts'),
  /**
   * 연습 파트너 모집 글 올리기(SOMA-1309) — 자유 칸에 실명으로 올라가고 모집 칸이 함께 남는다. 제목·내용·역할·시간대에 연락처가 있으면
   * 422 community_contact_info, 모집 칸이 비었거나 연습 방식이 모르는 값이면 400 invalid_recruitment 다.
   */
  createPartnerRecruitment: route('POST /v2/community/partner-recruitments'),
  /** 모집 마감 — 글쓴이만(남이면 403 not_author). 이미 마감했으면 그대로 돌려준다. */
  closePartnerRecruitment: route('POST /v2/community/posts/{post_id}/recruitment/close', { timeoutMs: 15_000 }),
  /** 내 글 고치기 — 제목·내용·사진 목록을 바꾼다(분류는 그대로). */
  updateCommunityPost: route('PATCH /v2/community/posts/{post_id}'),
  deleteCommunityPost: route('DELETE /v2/community/posts/{post_id}', { timeoutMs: 15_000 }),
  /** 좋아요 켜기·끄기. 응답의 수와 내 상태로 화면을 맞춘다. */
  likeCommunityPost: (postId: string, liked: boolean) =>
    route(liked ? 'POST /v2/community/posts/{post_id}/likes' : 'DELETE /v2/community/posts/{post_id}/likes', { timeoutMs: 15_000 })(postId),
  communityComments: (postId: string, cursor?: string | null) =>
    route('GET /v2/community/posts/{post_id}/comments')(postId, { cursor }),
  createCommunityComment: route('POST /v2/community/posts/{post_id}/comments'),
  deleteCommunityComment: route('DELETE /v2/community/comments/{comment_id}', { timeoutMs: 15_000 }),
  reportCommunityContent: route('POST /v2/community/reports'),
  /** 게시판 차단 — 그 사람의 글·댓글이 내 목록에서 빠진다. */
  blockCommunityUser: (userId: string) => route('POST /v2/community/blocks', { timeoutMs: 15_000 })({ user_id: userId }),

  /**
   * 대화를 연다. 두 사람의 대화가 이미 있으면 그 대화(200), 새 대화는 201 이다. 자기 자신 400, 없는 상대 404, 보이지 않는 글
   * 404 post_not_found, 차단 403 message_blocked, 하루 21번째 429 daily_conversation_limit.
   */
  startDirectConversation: route('POST /v2/messages/conversations'),
  /** 메시지가 있는 내 대화, 최근 것부터. */
  listConversations: (cursor?: string | null) => route('GET /v2/messages/conversations')({ cursor }),
  /** 대화방 머리 — 상대, 시작 글, 보낼 수 있는지. 참여자가 아니면 404. */
  conversation: route('GET /v2/messages/conversations/{conversation_id}'),
  /** 대화의 메시지, 최근 것부터. `cursor` 로 더 옛 것을 읽는다. */
  listMessages: (conversationId: string, cursor?: string | null) =>
    route('GET /v2/messages/conversations/{conversation_id}/messages')(conversationId, { cursor }),
  /** 보낸다. 같은 요청 id 의 재전송은 같은 메시지다(다시 보내기도 처음 id 를 쓴다). 하루 301번째는 429. */
  sendMessage: route('POST /v2/messages/conversations/{conversation_id}/messages', { idempotent: true }),
  /** 지금까지 온 메시지를 읽은 것으로 둔다. */
  markConversationRead: (conversationId: string, upToMessageId: string) =>
    route('POST /v2/messages/conversations/{conversation_id}/read', { timeoutMs: 15_000 })(conversationId, { up_to_message_id: upToMessageId }),
  /** 대화(상대) 신고. 같은 대화를 다시 신고하면 409. */
  reportConversation: route('POST /v2/messages/conversations/{conversation_id}/reports'),
  /** 프로필 「메시지」 배지 — 상대가 보냈고 아직 읽지 않은 메시지 수. */
  unreadMessageCount: route('GET /v2/messages/unread-count', { timeoutMs: 15_000 }),

  // include=community: 게시판 댓글·답글 알림도 받는다(SOMA-1304). 빼면 서버는 챌린지 알림만 준다.
  /** 묶음 20개씩, 묶음의 최신 사건 순. 토글을 꺼도 여기에는 쌓인다. */
  listNotifications: (cursor?: string) => route('GET /v2/me/notifications')({ include: 'community', cursor }),
  /**
   * 읽음 표시. 묶음을 열면 그 묶음의 사건 전부가, "모두 읽음"은 요청 시각·id 까지가 읽음이 된다
   * (그 뒤 도착한 것은 읽지 않음으로 남는다).
   */
  readNotifications: route('POST /v2/me/notifications/read', TOGGLE),
  /** 탭 배지 — 읽지 않은 묶음 수다. */
  unreadNotificationCount: () =>
    route('GET /v2/me/notifications/unread-count', { timeoutMs: 15_000 })({ include: 'community' }),
  /** 저장한 참여작(A15.5). 비공개·운영 숨김은 목록에서 빠지고 행은 남는다. */
  listSavedEntries: (cursor?: string) => route('GET /v2/me/saved-entries')({ cursor }),
  /**
   * 내 참여작(P03). 분류별 수(counts)는 서버가 전체로 세고 목록은 20개씩이다(삭제된 것은 오지 않는다). visibility 로
   * 한 분류만 받을 수 있다.
   */
  listMyChallengeEntries: (visibility?: 'public' | 'private' | 'under_review', cursor?: string) =>
    // 분류·이어 받기 없는 첫 장만 홈·커뮤니티·프로필이 같이 쓴다.
    remembered(visibility || cursor ? null : 'myChallengeEntries', route('GET /v2/me/challenge-entries')({ visibility, cursor })),

  // 입시 ----------------------------------------------------------------------
  // 공개 정보다. 가입 전에도 보여야 재방문 이유가 된다.
  /** 목록과 홈이 읽는 칸만 채워 온다. 나머지는 빈 값이고, 상세는 대학 하나를 따로 받는다(admissionsByUniversity). */
  admissions: () => route('GET /v2/admissions', { auth: false })({ view: 'list' }).then(normalizeAdmissions),
  /** 대학 하나만. 상세 화면이 쉰 곳치 공고를 통째로 받을 이유가 없다. */
  admissionsByUniversity: (universityId: string) =>
    route('GET /v2/admissions/{university_id}', { auth: false })(universityId).then(normalizeAdmissions),
  // 오디션 공고 -----------------------------------------------------------------
  // 공개 정보다(app.audition). 기능이 꺼진 서버는 빈 items를 준다.
  auditions: () => route('GET /v2/auditions', { auth: false })().then(normalizeAuditions),
};
