import { challengeFailures } from './failures.ts';
import { codePoints, normalizeChallengeLine } from './text.ts';
import { getAppConfig } from '../app-config.ts';
import {
  CHARACTER_MAX,
  LINE_MAX,
  SCENE_NOTE_MAX,
  WORK_MAX,
  type CreateChallengeBody,
} from './types.ts';

/**
 * 대사 등록(challenge.create) — A16.2 세 단계(대사 → 작품·인물·메모 → 기간)를 한 요청으로 만든다.
 *
 * 글자 수는 코드 포인트로 센다(이모지 하나 = 1자). 같은 시도의 재전송은 같은 요청 id 라 챌린지가
 * 하나이고, 본문을 고치면 새 id 로 간다. 개설한 사람은 자동으로 참여하지 않는다.
 */
export type ChallengeDraft = {
  line: string;
  work: string;
  character: string;
  sceneNote: string;
  durationDays: CreateChallengeBody['duration_days'];
};

export const emptyChallengeDraft: ChallengeDraft = {
  line: '',
  work: '',
  character: '',
  sceneNote: '',
  durationDays: 7,
};

/** 단계마다 다음으로 갈 수 있는지. 대사·작품은 필수, 인물·메모는 선택이다. */
export function stepComplete(draft: ChallengeDraft, step: 0 | 1 | 2): boolean {
  if (step === 2) return isDuration(draft.durationDays);
  const required = step === 0 ? draft.line : draft.work;
  return required.trim().length > 0 && !draftOverflow(draft);
}

/** 서버 설정의 기간 선택지 가운데 하나인가(SOMA-939). */
export function isDuration(value: number): boolean {
  return getAppConfig().challenge.durationsDays.includes(value);
}

/** 서버가 422로 막기 전에 화면이 먼저 막는다. 넘친 칸 이름을 돌려준다. */
export function draftOverflow(draft: ChallengeDraft): 'line' | 'work' | 'character' | 'sceneNote' | null {
  if (codePoints(normalizeChallengeLine(draft.line)) > LINE_MAX) return 'line';
  if (codePoints(draft.work.trim()) > WORK_MAX) return 'work';
  if (codePoints(draft.character.trim()) > CHARACTER_MAX) return 'character';
  if (codePoints(draft.sceneNote.trim()) > SCENE_NOTE_MAX) return 'sceneNote';
  return null;
}

export function buildCreateBody(requestId: string, draft: ChallengeDraft): CreateChallengeBody {
  const body: CreateChallengeBody = {
    request_id: requestId,
    line: normalizeChallengeLine(draft.line),
    work: draft.work.trim(),
    duration_days: draft.durationDays,
  };
  const character = draft.character.trim();
  const sceneNote = draft.sceneNote.trim();
  if (character) body.character = character;
  if (sceneNote) body.scene_note = sceneNote;
  return body;
}

export function fingerprintOf(body: CreateChallengeBody): string {
  return JSON.stringify([body.line, body.work, body.character ?? '', body.scene_note ?? '', body.duration_days]);
}

// 진행 중인 자기 대사와 중복되거나 한국 날짜로 세 개를 다 연 경우를 구분한다.
export const { classify: createFailure, message: createFailureMessage } = challengeFailures([
  ['duplicate', ['duplicate_challenge'], 'lineNew.errDuplicate'],
  ['invalid_duration', ['invalid_duration'], 'lineNew.errDuration'],
  ['daily_limit', ['daily_challenge_limit', 429], 'lineNew.errDailyLimit'],
  ['fingerprint_mismatch', ['request_fingerprint_mismatch'], 'lineNew.errInvalid'],
  ['member_only', ['member_only', 403], 'challenges.memberOnly'],
  ['invalid', [422], 'lineNew.errInvalid'],
], 'lineNew.errOther', 'lineNew.errOffline');
