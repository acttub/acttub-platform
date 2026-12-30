import assert from 'node:assert/strict';
import test from 'node:test';

import { canSubmitRecruit, isRecruitPost, isRecruiting, practiceModeLabel } from '../lib/community.ts';
import { api, id, jwtWithSubject, tokenStore } from './helpers/api-upload-task.mjs';

/** 연습 파트너 모집(SOMA-1309) — 모집 글 구분·모집 칸 검사와 API 요청 모양. */
const USER = { id: id(92), email: 'actor@test.dev', status: 'active' };

test.before(async () => {
  assert.equal(await tokenStore.setTokens(jwtWithSubject(USER.id), 'refresh-1', USER), true);
});

test('모집 글인지는 모집 정보가 있는지로만 가르고, 제목 단어는 보지 않는다', () => {
  const plain = { title: '[상대역 구함] 상대역 구해요', partner_recruitment: null };
  assert.equal(isRecruitPost(plain), false);
  assert.equal(isRecruiting(plain), false);
  assert.equal(isRecruitPost({ title: '일반' }), false);
  const open = { partner_recruitment: { roles: 'a', time_slots: 'b', practice_mode: 'online', status: 'open', closed_at: null } };
  const closed = { partner_recruitment: { ...open.partner_recruitment, status: 'closed', closed_at: '2026-12-22T00:00:00Z' } };
  assert.equal(isRecruiting(open), true);
  assert.equal(isRecruiting(closed), false);
  assert.equal(isRecruitPost(closed), true);
});

test('모집 글은 제목·역할·시간대·연습 방식이 다 있고 100자 안이어야 올릴 수 있다', () => {
  const ok = { title: '이 장면 같이 하실 분', roles: ' 여자 주인공 상대역 ', timeSlots: '평일 저녁', mode: 'online' };
  assert.equal(canSubmitRecruit(ok), true);
  assert.equal(canSubmitRecruit({ ...ok, title: ' ' }), false);
  assert.equal(canSubmitRecruit({ ...ok, roles: '   ' }), false);
  assert.equal(canSubmitRecruit({ ...ok, timeSlots: '' }), false);
  assert.equal(canSubmitRecruit({ ...ok, mode: null }), false);
  assert.equal(canSubmitRecruit({ ...ok, mode: 'phone' }), false);
  assert.equal(canSubmitRecruit({ ...ok, roles: '가'.repeat(101) }), false);
  assert.equal(canSubmitRecruit({ ...ok, roles: '가'.repeat(100) }), true);
});

test('연습 방식 이름은 앱 언어로, 모르는 값은 비운다', () => {
  assert.equal(practiceModeLabel('online'), '온라인');
  assert.equal(practiceModeLabel('in_person'), '대면');
  assert.equal(practiceModeLabel('either'), '상관없음');
  assert.equal(practiceModeLabel('x'), '');
  assert.equal(practiceModeLabel(null), '');
});

function capture(t, body = {}) {
  const calls = [];
  t.mock.method(globalThis, 'fetch', async (url, init = {}) => {
    const u = new URL(url);
    calls.push({ method: (init.method ?? 'GET').toUpperCase(), path: u.pathname + u.search, body: init.body ? JSON.parse(init.body) : null });
    return Response.json(body, { status: 200 });
  });
  return calls;
}

test('모집 중만 보기·모집 글 올리기·마감은 정한 경로와 본문으로 보낸다', async (t) => {
  const calls = capture(t, { posts: [] });
  await api.communityPosts({ recruiting: true });
  await api.communityPosts({ category: 'free', recruiting: false });
  await api.createPartnerRecruitment({ title: '제목', body: '내용', roles: '상대역', time_slots: '저녁', practice_mode: 'either' });
  await api.closePartnerRecruitment(id(5));
  assert.deepEqual(calls, [
    { method: 'GET', path: '/v2/community/posts?recruiting=true', body: null },
    { method: 'GET', path: '/v2/community/posts?category=free', body: null },
    { method: 'POST', path: '/v2/community/partner-recruitments', body: { title: '제목', body: '내용', roles: '상대역', time_slots: '저녁', practice_mode: 'either' } },
    { method: 'POST', path: `/v2/community/posts/${id(5)}/recruitment/close`, body: null },
  ]);
});
