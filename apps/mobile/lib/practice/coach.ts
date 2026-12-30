import { errorStatus, failures, isOfflineError } from '../api-request.ts';
import type { api } from '@/lib/api';
import { translate } from '../i18n.ts';
import type { CoachConversation, CoachMessage, CoachReplyBody, CoachStreamCallbacks, CoachTurnResult } from './types.ts';
import { COACH_ANSWER_MAX } from './types.ts';
import { readOptionalPracticeNote } from './note.ts';
import { readableText } from './readable-text.ts';

/**
 * 코치 대화 화면의 규칙(practice.coach). 코치의 행동 규칙(CONTRACT §7·§8, ADR-027)은 서버 것이고,
 * 여기는 앱이 지켜야 하는 것만 본다 — 보낼 수 있는지, 답이 300자를 넘는지, 응답이 몇 번 남았는지,
 * 오류를 어떻게 가르는지. 도움 버튼은 입력만 채우고 배우가 보내야 전송된다.
 */
export const COACH_END_WORD = '그만';

type CoachSessionApi = Pick<typeof api, 'getPractice' | 'getConversation' | 'getPracticeNote' | 'startConversation'>;

/**
 * 화면 재진입은 서버의 대화 id로 복원한다. 닫힌 대화에 start를 보내지 않는다.
 * 대화가 열려 있는데 코치 말이 아직 없으면(서버가 첫 질문을 미리 쓰는 중에 대화가 먼저 생긴 경우, SOMA-780) 읽기만 하고
 * 끝내지 않고 시작 요청을 한 번 보낸다. 서버는 같은 회차의 시작을 하나로 모아, 쓰는 중이면 끝나길 기다렸다가 저장된
 * 첫 질문을 돌려주고 없으면 새로 쓴다. 재조회 반복이 아니라 요청 한 번이라 무한히 되풀이되지 않는다.
 */
export async function loadCoachSession(api: CoachSessionApi, practiceId: string, requestId: string, conversationId?: string | null, stream?: CoachStreamCallbacks): Promise<CoachTurnResult> {
  const id = conversationId ?? (await api.getPractice(practiceId)).conversation_id;
  if (!id) return api.startConversation(practiceId, requestId, stream);
  const conversation = await api.getConversation(id);
  if (!isClosed(conversation) && !conversation.messages.some((m) => m.role === 'coach')) {
    return api.startConversation(practiceId, requestId, stream);
  }
  const note = isClosed(conversation) ? await readOptionalPracticeNote(api.getPracticeNote, practiceId) : null;
  return { conversation, message: null, note };
}

export type CoachInput = {
  text: string;
  waiting: boolean;
  closed: boolean;
  conversationId: string | null;
};

export function canSendAnswer(input: CoachInput): boolean {
  const text = input.text.trim();
  return Boolean(text && !input.waiting && !input.closed && input.conversationId) && !answerTooLong(text) && readableText(text);
}

/** 서버가 422로 막기 전에 화면이 먼저 막는다. */
export function answerTooLong(text: string): boolean {
  return text.trim().length > COACH_ANSWER_MAX;
}

export function buildReplyBody(input: {
  conversation: Pick<CoachConversation, 'id' | 'revision'>;
  requestId: string;
  text: string;
}): CoachReplyBody {
  return {
    conversation_id: input.conversation.id,
    request_id: input.requestId,
    text: input.text.trim(),
    revision: input.conversation.revision,
  };
}

/** 코치 응답이 몇 번 남았는지. 상한은 시작 응답을 포함해 기존 갈래 8, 신형 10이다. */
export function remainingCoachReplies(conversation: Pick<CoachConversation, 'coach_reply_count' | 'reply_limit'>): number {
  return Math.max(0, conversation.reply_limit - conversation.coach_reply_count);
}

/** 다음 답이 마지막 코치 응답(마무리)인지 — 화면이 미리 알린다. */
export function nextReplyWraps(conversation: Pick<CoachConversation, 'coach_reply_count' | 'reply_limit'>): boolean {
  return remainingCoachReplies(conversation) <= 1;
}

/**
 * 정리 화면의 「대화 이어하기」(SOMA-782, pen ⓐ4)를 보일 수 있는가. 닫힌 대화일 때만이다.
 * 코치 응답 상한에 가까우면 서버가 409 conversation_limit_reached 로 막고 화면은 안내만 한다.
 */
export function canContinueConversation(conversation: Pick<CoachConversation, 'status' | 'id'> | null): boolean {
  return Boolean(conversation && isClosed(conversation));
}

export function isClosed(conversation: Pick<CoachConversation, 'status'> | null): boolean {
  return conversation?.status === 'closed';
}

/** 화면에 그리는 순서는 turn_index 다. 서버가 순서를 정한다. */
export function orderedMessages(conversation: Pick<CoachConversation, 'messages'>): CoachMessage[] {
  return [...conversation.messages].sort((a, b) => a.turn_index - b.turn_index);
}

/** 말풍선으로 그릴 말. 「마치기」가 보낸 끝 신호는 배우가 쓴 말이 아니라 뺀다(10/26). */
export function visibleMessages(conversation: Pick<CoachConversation, 'messages'>): CoachMessage[] {
  return orderedMessages(conversation).filter((m) => m.role === 'coach' || m.text.trim() !== COACH_END_WORD);
}

/**
 * 질문 대화의 답 버튼(pen 「질문 대화」 예시 답 칩). 서버가 지금 질문에 맞춰 준 예시 답 1~2개 뒤에 「잘 모르겠어요」를 둔다.
 * 고정 「맞아요·아니요」는 코치가 "A예요, B예요?"로 물어도 같아서 뺐다. 목적별 코칭은 purpose.choices 를 그대로 쓰므로 여기서는 비운다.
 * 질문을 기다리는 동안·닫힌 대화·마지막 말이 코치 질문이 아닐 때는 버튼이 없다.
 */
export function answerChoices(conversation: CoachConversation | null, opts: { busy: boolean }): string[] {
  if (!conversation || opts.busy || isClosed(conversation) || conversation.purpose) return [];
  const last = orderedMessages(conversation).at(-1);
  if (last?.role !== 'coach') return [];
  const examples = (conversation.answer_examples ?? []).map((label) => label.trim()).filter(Boolean).slice(0, 2);
  const unsure = translate('coach.quickUnsure');
  return [...examples.filter((label) => label !== unsure), unsure];
}

const failureByCode = failures({
  conversation_conflict: 'conflict', // 다른 곳이 먼저 답했다. 입력을 남겨 두고 최신 대화를 다시 읽는다.
  conversation_closed: 'closed', // 닫힌 대화로 돌아가면 새 회차로 이어 간다.
  analysis_not_ready: 'not_ready',
  conversation_limit_reached: 'limit_reached', // 응답 상한에 가깝다.
  conversation_not_resumable: 'not_resumable', // 옛 갈래·연기가 아니어서 끊긴 대화다.
  request_fingerprint_mismatch: 'fingerprint_mismatch',
  unreadable_text: 'unreadable', // 결합 기호를 쌓은 글 등
});

const failureText = {
  conflict: 'coach.conflict',
  closed: 'coach.closed',
  not_ready: 'coach.notReady',
  limit_reached: 'coach.continueLimit',
  not_resumable: 'coach.continueNotResumable',
  too_long: 'coach.answerTooLong',
  unreadable: 'coach.answerUnreadable',
  fingerprint_mismatch: 'errors.requestChanged',
  offline: 'coach.offline',
  other: 'coach.sendFail',
} as const;

export type CoachFailure = { kind: keyof typeof failureText };

export function coachFailure(error: unknown): CoachFailure {
  // 422여도 서버가 요청 번호 충돌·허용하지 않는 글자를 알려 주면 그 까닭이 먼저다.
  const kind = failureByCode(error);
  if (kind !== 'other') return { kind };
  if (errorStatus(error) === 422) return { kind: 'too_long' };
  return { kind: isOfflineError(error) ? 'offline' : 'other' };
}

export function coachFailureMessage(failure: CoachFailure): string {
  return translate(failureText[failure.kind]);
}
