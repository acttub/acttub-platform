import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError } from '../lib/api-request.ts';
import {
  QUESTION_MAX,
  canSubmitFeedbackRequest,
  feedbackDurationLabel,
  feedbackRequestFailure,
  feedbackVideoNotice,
} from '../lib/feedback-request.ts';

/** 연습 영상 피드백 요청(SOMA-1307) 화면 규칙. 서버 계약은 docs/specs/community/README.md. */
const apiError = (status, detail) => new ApiError(status, 'x', typeof detail === 'string' ? detail : 'validation_error', detail);

test('궁금한 점이 있고 얼굴·목소리 공개 안내를 확인해야 올릴 수 있다', () => {
  assert.equal(canSubmitFeedbackRequest({ question: '표정이 어색한가요?', acknowledged: true }), true);
  assert.equal(canSubmitFeedbackRequest({ question: '표정이 어색한가요?', acknowledged: false }), false);
  assert.equal(canSubmitFeedbackRequest({ question: '   ', acknowledged: true }), false);
  assert.equal(canSubmitFeedbackRequest({ question: 'ㄱ'.repeat(QUESTION_MAX + 1), acknowledged: true }), false);
  assert.equal(canSubmitFeedbackRequest({ question: 'ㄱ'.repeat(QUESTION_MAX), acknowledged: true }), true);
});

test('올리기 실패는 연락처·영상 없음·회원 전용·그 밖으로 가른다', () => {
  assert.equal(feedbackRequestFailure(apiError(422, 'community_contact_info')), 'contact');
  assert.equal(feedbackRequestFailure(apiError(422, 'video_not_ready')), 'video_gone');
  assert.equal(feedbackRequestFailure(apiError(404, 'video_not_found')), 'video_gone');
  assert.equal(feedbackRequestFailure(apiError(403, 'member_only')), 'member_only');
  assert.equal(feedbackRequestFailure(apiError(403, 'account_deactivated')), 'other');
  assert.equal(feedbackRequestFailure(apiError(500, 'boom')), 'other');
  assert.equal(feedbackRequestFailure(new Error('offline')), 'other');
});

test('재생할 수 없는 영상 상태는 글쓴이와 다른 사람에게 다른 문장을 준다', () => {
  assert.equal(feedbackVideoNotice('available', true), null);
  assert.match(feedbackVideoNotice('withdrawn', true), /철회했어요/);
  assert.match(feedbackVideoNotice('withdrawn', false), /글쓴이가/);
  assert.match(feedbackVideoNotice('unavailable', false), /볼 수 없어요/);
});

test('영상 길이는 m:ss 이고 모르면 비운다', () => {
  assert.equal(feedbackDurationLabel(42_000), '0:42');
  assert.equal(feedbackDurationLabel(125_400), '2:05');
  assert.equal(feedbackDurationLabel(0), null);
  assert.equal(feedbackDurationLabel(null), null);
});
