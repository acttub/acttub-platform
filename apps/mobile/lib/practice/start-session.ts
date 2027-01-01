import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { errorCode, errorStatus, isOfflineError } from '@/lib/api-request';
import { translate as t } from '@/lib/i18n';
import { videoErrorMessage } from '@/lib/library/video-checks';
import { rememberAgreedRights } from '@/lib/practice/rights-memory';
import { markSceneCoached } from '@/lib/practice/scene-takes';
import { startPractice } from '@/lib/practice/session-state';
import { buildContinueBody, buildStartBody, type VideoStart } from '@/lib/practice/start';
import type { CreateReadingPracticeBody, CreateTalkPracticeBody, Practice } from '@/lib/practice/types';

/**
 * 연습 시작과 실패 처리(practice.start · practice.resume). 새 연습 화면, 홈의 「영상 올리는 중」 카드, 리딩을 마친 뒤의
 * 코칭 카드가 같은 것을 쓴다. 화면은 이동과 창 띄우기만 한다.
 *
 * 한 번의 시도는 같은 요청 id 를 쓴다 — 같은 본문을 다시 보내면 회차가 하나다.
 */
export async function startWithVideo(
  owner: string | null | undefined,
  request: { requestId: string; videoId: string },
  start: VideoStart,
): Promise<Practice> {
  const input = { ...start, ...request };
  const practice = start.continueFrom
    ? await api.continuePractice(start.continueFrom.practiceId, buildContinueBody(input))
    : await api.createPractice(buildStartBody(input));
  void rememberAgreedRights(owner);
  if (start.scriptId) void markSceneCoached(owner, start.scriptId, practice.root_id);
  logEvent('practice_start', { ordinal: practice.ordinal, continued: Boolean(start.continueFrom) });
  return practice;
}

/** 영상 없이 시작한다 — 말로 코칭이나 리딩 녹음. 분석이 없어, 여기서 든 회차로 코치 화면(/coach)이 바로 대화한다. */
export async function startWithoutVideo(body: CreateTalkPracticeBody | CreateReadingPracticeBody): Promise<Practice> {
  const practice = await api.createPractice(body);
  startPractice({
    practiceId: practice.id,
    rootId: practice.root_id,
    ordinal: practice.ordinal,
    conversationId: null,
    createdAt: practice.created_at,
    scene: { situation: '', character: '', goal: '' },
    videoUri: '',
    playbackUrl: null,
  });
  logEvent('practice_start', {
    ordinal: 1,
    continued: false,
    without_video: true,
    ...('reading_session_id' in body ? { from_reading: true } : null),
  });
  return practice;
}

export type StartFailureNext =
  /** 이어하려던 묶음에 열린 회차가 있다 — 그 대화로 간다. */
  | { go: 'coach'; practiceId: string }
  /** 무료 한도를 다 썼다 — Pro·광고 보상 안내를 띄운다. */
  | { go: 'pro' }
  | { go: 'message'; text: string };

// 시작·재분석 모두 같은 안내를 하는 서버 거절만 여기서 고른다.
export async function resolvePracticeRejection(code: string | null, rootId: string | null): Promise<StartFailureNext | null> {
  if (code === 'free_daily_coaching_limit') return { go: 'pro' };
  if (rootId && code === 'practice_in_progress') {
    // 409 의 본문은 코드뿐이라 회차 id 는 묶음에서 읽는다.
    const group = await api.getPracticeGroup(rootId).catch(() => null);
    if (group?.in_progress_practice_id) return { go: 'coach', practiceId: group.in_progress_practice_id };
    return { go: 'message', text: t('start.inProgressBody') };
  }
  // 시작은 늘 다 올라간 영상으로 한다 — 그 뒤에 지워진 영상이다.
  if (code === 'video_not_ready') return { go: 'message', text: t('start.videoGone') };
  if (code === 'guest_daily_analysis_limit') return { go: 'message', text: t('start.dailyLimit') };
  return null;
}

/**
 * 시작이 실패한 뒤 할 일. rootId 는 이어하던 묶음이다 — 열린 회차는 묶음마다 하나라 새 시작은 409 를 받지 않는다.
 * fallback 은 까닭을 모를 때의 문구다. 없으면 영상 오류 문구를 쓴다.
 */
export async function resolveStartFailure(error: unknown, rootId: string | null, fallback?: string): Promise<StartFailureNext> {
  const next = await resolvePracticeRejection(errorCode(error), rootId);
  if (next) return next;
  if (errorStatus(error) === 429) return { go: 'message', text: t('start.dailyLimit') };
  if (isOfflineError(error)) return { go: 'message', text: t('start.offline') };
  return { go: 'message', text: fallback ?? videoErrorMessage(error) };
}
