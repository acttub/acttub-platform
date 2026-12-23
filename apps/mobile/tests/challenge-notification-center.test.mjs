import assert from 'node:assert/strict';
import test from 'node:test';

import {
  badgeText,
  challengePushTarget,
  communityPushPath,
  groupLabel,
  markAllRead,
  markGroupRead,
  sortGroups,
  targetOf,
  toggleOffNotice,
  unavailableMessage,
  viewDigestTarget,
} from '../lib/challenge/notification-center.ts';

const group = (over = {}) => ({
  group_key: 'g1',
  kind: 'entry_liked',
  actor_count: 1,
  actor_name: '윤서',
  challenge_id: 'challenge-1',
  entry_id: 'entry-1',
  comment_id: null,
  latest_at: '2026-09-21T02:00:00Z',
  read: false,
  target_available: true,
  ...over,
});

test('challenge.notification: 묶음 한 줄은 누가 했는지 인스타처럼 말한다', () => {
  assert.equal(groupLabel(group({ actor_count: 1 })), '윤서님이 좋아요를 눌렀어요');
  assert.equal(groupLabel(group({ actor_count: 30 })), '윤서님 외 29명이 좋아요를 눌렀어요');
  assert.equal(groupLabel(group({ kind: 'entry_commented', actor_count: 1, comment_excerpt: '넘 잘하셔요' })), '윤서님이 댓글을 달았어요: 넘 잘하셔요');
  assert.equal(groupLabel(group({ kind: 'entry_commented', actor_count: 4 })), '윤서님 외 3명이 댓글을 달았어요');
  assert.equal(groupLabel(group({ actor_name: '탈퇴한 사용자', actor_count: 1 })), '누군가 좋아요를 눌렀어요');
  assert.equal(groupLabel(group({ actor_name: null, actor_count: 3 })), '3명이 좋아요를 눌렀어요');
  // 종료는 수를 말하지 않는다.
  assert.doesNotMatch(groupLabel(group({ kind: 'challenge_ended', actor_count: 1 })), /1/);
});

test('challenge.notification: 목록은 묶음의 최신 사건 순이고 20개씩이다', () => {
  const sorted = sortGroups([
    group({ group_key: 'a', latest_at: '2026-09-20T02:00:00Z' }),
    group({ group_key: 'b', latest_at: '2026-09-21T02:00:00Z' }),
    group({ group_key: 'c', latest_at: '2026-09-19T02:00:00Z' }),
  ]);

  assert.deepEqual(sorted.map((g) => g.group_key), ['b', 'a', 'c']);
});

test('challenge.notification: 배지 문구는 99를 넘으면 99+ 이고 0이면 달지 않는다', () => {
  assert.equal(badgeText(2), '2');
  assert.equal(badgeText(0), null);
  assert.equal(badgeText(120), '99+');
});

test('challenge.notification: 묶음을 열면 그 묶음이 읽음이 되고 모두 읽음은 그 시각까지만이다', () => {
  const groups = [
    group({ group_key: 'new', latest_at: '2026-09-21T05:00:00Z' }),
    group({ group_key: 'old', latest_at: '2026-09-21T01:00:00Z' }),
  ];

  assert.deepEqual(markGroupRead(groups, 'old').map((g) => g.read), [false, true]);
  // 모두 읽음(2026-09-21T02:00:00Z) 뒤에 도착한 것은 읽지 않음으로 남는다.
  const afterAll = markAllRead(groups, { at: '2026-09-21T02:00:00Z', groupKey: 'zzz' });
  assert.deepEqual(afterAll.map((g) => g.read), [false, true]);
});

test('challenge.notification: 묶음을 누르면 대상으로 가고 볼 수 없으면 안내만 한다', () => {
  assert.deepEqual(targetOf(group()), { kind: 'entry', challengeId: 'challenge-1', entryId: 'entry-1' });
  assert.deepEqual(targetOf(group({ kind: 'challenge_ended', entry_id: null })), {
    kind: 'challenge',
    challengeId: 'challenge-1',
  });
  // 비공개·삭제·숨김·차단으로 보이지 않으면 이동하지 않는다.
  assert.deepEqual(targetOf(group({ target_available: false })), { kind: 'unavailable' });
  // 내 참여작이 운영 확인 중이라 숨겨졌으면 열 수 없는 이유를 따로 말한다.
  const hidden = targetOf(group({ target_available: false, target_hidden: true }));
  assert.deepEqual(hidden, { kind: 'unavailable', hidden: true });
  assert.match(unavailableMessage(hidden), /운영 확인 중/);
  assert.doesNotMatch(unavailableMessage(), /운영 확인 중/);
  assert.match(unavailableMessage(), /볼 수 없는/);
  // 없앤 AI 리포트 알림은 챌린지 화면으로, 챌린지를 모르면 홈으로 간다(SOMA-820).
  assert.deepEqual(targetOf(group({ kind: 'entry_ai_report_ready', target_available: false })), {
    kind: 'challenge',
    challengeId: 'challenge-1',
  });
  assert.deepEqual(targetOf(group({ kind: 'entry_ai_report_ready', challenge_id: null })), { kind: 'home' });
  // 목록에서는 보이지 않는다.
  assert.deepEqual(sortGroups([group({ kind: 'entry_ai_report_ready' })]), []);
});

test('challenge.notification: 토글을 꺼도 알림함에는 쌓인다고 알린다', () => {
  assert.equal(toggleOffNotice(true), null);
  assert.match(toggleOffNotice(false), /쌓여요/);
});

test('challenge.notification: 푸시에는 식별자만 있고 그것으로 알림함을 연다', () => {
  assert.deepEqual(challengePushTarget({ kind: 'challenge_notification', group_key: 'g1' }), { groupKey: 'g1' });
  assert.deepEqual(challengePushTarget({ type: 'challenge_notification', notification_id: 'n1' }), {
    notificationId: 'n1',
  });
  // 다른 푸시(분석 완료)는 여기서 열지 않는다.
  assert.equal(challengePushTarget({ kind: 'analysis_complete', practice_id: 'p1' }), null);
  assert.equal(challengePushTarget(null), null);
});

test('challenge.notification: 하루 조회 요약 푸시를 누르면 그날 가장 많이 본 참여작, 없으면 챌린지 탭으로 간다(SOMA-958)', () => {
  const id = '0b9c6f1e-2d3a-4b5c-8d7e-9f0a1b2c3d4e';
  assert.equal(viewDigestTarget({ kind: 'entry_views_daily', type: 'entry_views_daily', entry_id: id }), '/entry/' + id);
  assert.equal(viewDigestTarget({ type: 'entry_views_daily', entry_id: id }), '/entry/' + id);
  assert.equal(viewDigestTarget({ kind: 'entry_views_daily' }), '/challenges');
  assert.equal(viewDigestTarget({ kind: 'entry_views_daily', entry_id: '../x' }), '/challenges');
  assert.equal(viewDigestTarget({ kind: 'challenge_notification', group_key: 'g1' }), null);
  assert.equal(viewDigestTarget(null), null);
  // 조회 요약은 알림함으로 보내지 않는다(알림함 행이 없다).
  assert.equal(challengePushTarget({ kind: 'entry_views_daily', entry_id: id }), null);
});

test('게시판 알림(SOMA-1304): 문구는 내 글·내 댓글을 말하고 익명 작성자는 「누군가」로만 말한다', () => {
  const c = (over) => group({ challenge_id: null, entry_id: null, post_id: 'p1', community_comment_id: 'c1', ...over });
  assert.equal(groupLabel(c({ kind: 'post_commented' })), '윤서님이 내 글에 댓글을 달았어요');
  assert.equal(groupLabel(c({ kind: 'post_commented', actor_count: 3 })), '윤서님 외 2명이 내 글에 댓글을 달았어요');
  assert.equal(groupLabel(c({ kind: 'comment_replied', comment_excerpt: '저도요' })), '윤서님이 내 댓글에 답글을 달았어요: 저도요');
  assert.equal(groupLabel(c({ kind: 'comment_replied', actor_count: 0, actor_name: null })), '누군가 내 댓글에 답글을 달았어요');
  assert.equal(groupLabel(c({ kind: 'post_commented', actor_count: 0, actor_name: null })), '누군가 내 글에 댓글을 달았어요');
});

test('게시판 알림(SOMA-1304): 글·댓글로 가고, 볼 수 없으면 안내만 한다', () => {
  const c = (over) => group({ kind: 'comment_replied', challenge_id: null, entry_id: null, post_id: 'p1', community_comment_id: 'c1', ...over });
  assert.deepEqual(targetOf(c({})), { kind: 'post', postId: 'p1', commentId: 'c1' });
  const gone = targetOf(c({ target_available: false }));
  assert.deepEqual(gone, { kind: 'unavailable', post: true });
  assert.deepEqual(targetOf(c({ post_id: null })), { kind: 'unavailable', post: true });
  assert.equal(unavailableMessage(gone), '볼 수 없는 글이에요');
});

test('게시판 푸시(SOMA-1304): 글과 댓글 id 로 글 화면 주소를 만들고 다른 푸시·잘못된 id 는 null 이다', () => {
  const p = '123e4567-e89b-12d3-a456-426614174000';
  const c = '223e4567-e89b-12d3-a456-426614174000';
  assert.equal(communityPushPath({ type: 'challenge_notification', kind: 'post_commented', post_id: p, community_comment_id: c }),
    `/community-post?id=${p}&commentId=${c}`);
  assert.equal(communityPushPath({ kind: 'comment_replied', post_id: p }), `/community-post?id=${p}`);
  assert.equal(communityPushPath({ kind: 'comment_replied', post_id: 'not-uuid' }), null);
  assert.equal(communityPushPath({ kind: 'entry_commented', post_id: p }), null);
  assert.equal(communityPushPath(null), null);
});
