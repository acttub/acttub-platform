import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError } from '../lib/api-request.ts';
import {
  BODY_MAX,
  TITLE_MAX,
  COMMUNITY_REPORT_REASONS,
  authorId,
  avatarSeed,
  MAX_IMAGES,
  boardFailure,
  bodyCounter,
  bodyPreview,
  canSubmitPost,
  hasPostTitle,
  postHeading,
  commentAnonymousPreview,
  postAnonymousPreview,
  categoryChips,
  displayName,
  boardListFailure,
  commentSections,
  postFailure,
  threadComments,
  EMPTY_COMPOSER,
  hasCommentText,
  withReplyTo,
  draftsFromPost,
  imageIdsOf,
  imagesState,
  isHiddenPost,
  isMine,
  isPostAuthor,
  listThumb,
  metaLine,
  postWriteFailure,
  remainingSlots,
  takeAllowed,
} from '../lib/community.ts';

/**
 * 배우 게시판(SOMA-873) 화면 규칙. 서버는 예전 /v2/community 계약에 author_name·is_mine·status 를 더하고,
 * 연락처가 든 글은 422 community_contact_info 로 막는다.
 */

test('이름은 author_name, 없으면 배우로 보여준다', () => {
  assert.equal(displayName({ author_name: '하늘' }), '하늘');
  assert.equal(displayName({ author_name: '  ' }), '배우');
  for (const name of ['글쓴이', '익명', '익명3']) assert.equal(displayName({ anonymous: true, author_name: name }), name);
  assert.equal(displayName({ anonymous: true, author: { alias: '익명2' } }), '익명2');
  assert.equal(displayName({ author_name: null }), '배우');
  assert.equal(displayName({}), '배우');
  // 되살린 첫 판 서버가 author.nickname 만 줘도 이름이 빠지지 않는다.
  assert.equal(displayName({ author_name: null, author: { nickname: '달빛' } }), '달빛');
});

test('내 글 여부는 is_mine, 없으면 예전 mine 을 본다', () => {
  assert.equal(isMine({ is_mine: true }), true);
  assert.equal(isMine({ is_mine: false, mine: true }), false);
  assert.equal(isMine({ mine: true }), true);
  assert.equal(isMine({}), false);
});

test('기본 얼굴 색은 작성자 id 로, 없으면 이름으로 정한다', () => {
  assert.equal(authorId({ author: { id: 'u1' } }), 'u1');
  assert.equal(authorId({ author: null }), null);
  assert.equal(avatarSeed({ author: { id: 'u1' }, author_name: '하늘' }), 'u1');
  assert.equal(avatarSeed({ author_name: '하늘' }), '하늘');
});

test('신고로 가려진 글은 status hidden 이다', () => {
  assert.equal(isHiddenPost({ status: 'hidden' }), true);
  assert.equal(isHiddenPost({ status: 'visible' }), false);
  assert.equal(isHiddenPost({}), false);
});

const post = (over = {}) => ({
  id: 'p1',
  category_slug: 'question',
  category_name: '질문',
  title: '독백 2분 넘으면 감점인가요?',
  body: '본문',
  like_count: 0,
  comment_count: 0,
  liked_by_me: false,
  created_at: '2026-11-02T00:00:00Z',
  ...over,
});
const comment = (over = {}) => ({ id: 'c1', post_id: 'p1', body: '댓글', created_at: '2026-11-02T00:00:00Z', ...over });

test('글쓴이 배지는 같은 작성자 id 일 때, id 가 없으면 내 글에 내가 단 댓글일 때 붙는다', () => {
  assert.equal(isPostAuthor(post({ author: { id: 'u1' } }), comment({ author: { id: 'u1' } })), true);
  assert.equal(isPostAuthor(post({ author: { id: 'u1' } }), comment({ author: { id: 'u2' } })), false);
  assert.equal(isPostAuthor(post({ is_mine: true }), comment({ is_mine: true })), true);
  assert.equal(isPostAuthor(post({ is_mine: false }), comment({ is_mine: true })), false);
});

test('미리보기는 줄바꿈을 눕힌다', () => {
  assert.equal(bodyPreview('첫 줄\n\n둘째 줄  '), '첫 줄 둘째 줄');
});

test('목록 메타는 이름 · 상대 시각이다', () => {
  const now = new Date('2026-11-02T00:12:00Z');
  assert.equal(metaLine({ author_name: '하늘', created_at: '2026-11-02T00:00:00Z' }, now), '하늘 · 12분 전');
  assert.equal(metaLine({ author_name: null, created_at: 'bad' }, now), '배우');
});

test('분류 칩 맨 앞에는 전체가 오고 서버 분류를 그대로 잇는다', () => {
  const chips = categoryChips([
    { slug: 'question', name: '질문' },
    { slug: 'audition', name: '오디션 정보' },
  ]);
  assert.deepEqual(chips, [
    { slug: '', name: '전체' },
    { slug: 'question', name: '질문' },
    { slug: 'audition', name: '오디션 정보' },
  ]);
});

test('올리기는 분류·내용이 있고(제목은 선택) 길이 안일 때만 켠다', () => {
  assert.equal(canSubmitPost({ category: null, title: '제목', body: '내용' }), false);
  assert.equal(canSubmitPost({ category: 'free', title: ' ', body: '내용' }), true);
  assert.equal(canSubmitPost({ category: 'free', title: '', body: '내용' }), true);
  assert.equal(canSubmitPost({ category: 'free', title: '', body: '  \n ' }), false);
  assert.equal(canSubmitPost({ category: 'free', title: '가'.repeat(TITLE_MAX + 1), body: '내용' }), false);
  assert.equal(canSubmitPost({ category: 'free', title: '제목', body: '' }), false);
  assert.equal(canSubmitPost({ category: 'free', title: '제목', body: '내용' }), true);
  assert.equal(canSubmitPost({ category: 'free', title: '제목', body: '가'.repeat(BODY_MAX + 1) }), false);
});

test('글자 수는 n / 2,000 으로 보인다', () => {
  assert.equal(bodyCounter(''), '0 / 2,000');
  assert.equal(bodyCounter('가'.repeat(1234)), '1,234 / 2,000');
});

// 서버는 연락처를 422 {"detail":"community_contact_info"} 로 준다 — 다른 422 사유와 같이 detail 글자다.
const apiError = (status, detail) => new ApiError(status, 'x', typeof detail === 'string' ? detail : 'validation_error', detail);

test('422 detail community_contact_info 만 연락처 실패로 본다', () => {
  assert.equal(postWriteFailure(apiError(422, 'community_contact_info')), 'contact');
  assert.equal(postWriteFailure(apiError(422, [{ loc: ['body', 'title'] }])), 'other');
  assert.equal(postWriteFailure(apiError(422, 'validation')), 'other');
  assert.equal(postWriteFailure(new Error('offline')), 'other');
});

test('사진 수·사진 오류(400)와 회원 전용(403)을 가른다', () => {
  assert.equal(postWriteFailure(apiError(400, 'too_many_images')), 'too_many_images');
  assert.equal(postWriteFailure(apiError(400, 'invalid_image')), 'invalid_image');
  assert.equal(postWriteFailure(apiError(403, 'member_only')), 'member_only');
  assert.equal(postWriteFailure(apiError(403, 'account_deactivated')), 'other');
});

test('묶으려는 챌린지가 내려갔으면(404 challenge_not_found) 다른 404·실패와 가른다', () => {
  assert.equal(postWriteFailure(apiError(404, 'challenge_not_found')), 'line_gone');
  assert.equal(postWriteFailure(apiError(404, 'category_not_found')), 'other');
  assert.equal(boardFailure(apiError(404, 'challenge_not_found')), 'line_gone');
  assert.equal(boardFailure(apiError(404, 'post_not_found')), 'other');
});

test('게시판을 못 읽은 까닭 — 게스트는 회원 전용, 탈퇴 계정은 따로, 그 밖은 다시 시도', () => {
  assert.equal(boardFailure(apiError(403, 'member_only')), 'member_only');
  assert.equal(boardFailure(apiError(403, 'account_deactivated')), 'deactivated');
  assert.equal(boardFailure(apiError(500, 'boom')), 'other');
  assert.equal(boardFailure(new Error('offline')), 'other');
});

test('목록 썸네일은 첫 사진과 장수다', () => {
  assert.equal(listThumb({ images: [] }), null);
  assert.equal(listThumb({}), null);
  assert.deepEqual(listThumb({ images: [{ id: 'i1', url: 'u1' }, { id: 'i2', url: 'u2' }] }), { url: 'u1', count: 2 });
});

const draft = (n, status = 'done') => ({ key: `k${n}`, uri: `file:///p${n}.jpg`, imageId: status === 'done' ? `img${n}` : null, status });

test('사진은 5장까지 — 여러 장 고르면 남은 자리만큼 앞에서 자른다', () => {
  assert.equal(MAX_IMAGES, 5);
  assert.equal(remainingSlots([]), 5);
  assert.equal(remainingSlots([draft(1), draft(2)]), 3);
  assert.deepEqual(takeAllowed(['a', 'b', 'c', 'd', 'e', 'f', 'g'], []), ['a', 'b', 'c', 'd', 'e']);
  assert.deepEqual(takeAllowed(['a', 'b', 'c'], [draft(1), draft(2), draft(3), draft(4)]), ['a']);
  assert.deepEqual(takeAllowed(['a'], [1, 2, 3, 4, 5].map((n) => draft(n))), []);
});

test('글에 싣는 사진 id 는 보이는 순서대로, 다 올라간 것만', () => {
  assert.deepEqual(imageIdsOf([draft(2), draft(9, 'uploading'), draft(1), draft(3, 'failed')]), ['img2', 'img1']);
});

test('올리는 중이 하나라도 있으면 uploading, 실패가 있으면 failed', () => {
  assert.equal(imagesState([]), 'ready');
  assert.equal(imagesState([draft(1), draft(2, 'failed'), draft(3, 'uploading')]), 'uploading');
  assert.equal(imagesState([draft(1), draft(2, 'failed')]), 'failed');
  assert.equal(imagesState([draft(1)]), 'ready');
});

test('고치는 글의 기존 사진은 다 올라간 사진으로 줄에 들어온다', () => {
  assert.deepEqual(draftsFromPost({ images: [{ id: 'i1', url: 'https://cdn/1.jpg' }] }), [
    { key: 'server-i1', uri: 'https://cdn/1.jpg', imageId: 'i1', status: 'done' },
  ]);
  assert.deepEqual(draftsFromPost({}), []);
});

test('신고 사유는 게시판 서버 계약 다섯 가지다', () => {
  assert.deepEqual([...COMMUNITY_REPORT_REASONS], ['spam', 'abuse', 'sexual', 'privacy', 'other']);
});

// 11/2 폰 QA — 영어 앱에서 분류 칩·글 분류가 서버 이름(한국어)으로 나왔다. 아는 분류는 앱 언어로 그린다.
test('아는 분류는 앱 언어 이름, 모르는 분류는 서버 이름', async () => {
  const { categoryLabel, categoryChips, fallbackCategories } = await import('../lib/community.ts');
  assert.equal(categoryLabel('partner', 'partner-from-server'), '상대역 구함');
  assert.equal(categoryLabel('new_kind', '새 분류'), '새 분류');
  assert.equal(categoryLabel(null, null), '');
  assert.deepEqual(categoryChips([{ slug: 'free', name: 'x' }]).map((c) => c.name), ['전체', '자유']);
  // 분류 목록을 못 받았을 때도 칩이 「전체」 하나만 남지 않는다.
  assert.deepEqual(fallbackCategories().map((c) => c.slug), ['free', 'question', 'promo']);
});

test('threadComments: 답글을 상위 댓글 바로 아래 작성순으로 묶고, 상위가 없는 답글은 제자리에서 들여 쓴다', () => {
  const c = (id, parent) => ({ id, post_id: 'p', body: id, created_at: '2026-12-22T00:00:00Z', parent_comment_id: parent ?? null });
  const rows = threadComments([c('a'), c('b'), c('a1', 'a'), c('x1', 'missing'), c('a2', 'a'), c('b1', 'b')]);
  assert.deepEqual(rows.map((r) => [r.comment.id, r.reply]), [
    ['a', false], ['a1', true], ['a2', true], ['b', false], ['b1', true], ['x1', true],
  ]);
  assert.deepEqual(threadComments([]), []);
});

test('commentSections: 받은 순서와 상관없이 작성순이고, 덜 받았을 때 내가 쓴 댓글과 그 답글만 따로 가른다', () => {
  const c = (id, minute, parent) => ({ id, post_id: 'p', body: id, created_at: `2026-12-22T00:0${minute}:00Z`, parent_comment_id: parent ?? null });
  const ids = (rows) => rows.map((r) => r.comment.id);
  const all = [c('z', 9), c('b', 2), c('a', 1), c('z1', 9, 'z'), c('a1', 5, 'a'), c('b0', 2)];
  const late = commentSections(all, [c('z', 9)], true);
  assert.deepEqual([ids(late.rows), ids(late.late)], [['a', 'a1', 'b', 'b0'], ['z', 'z1']]);
  const done = commentSections(all, [c('z', 9)], false);
  assert.deepEqual([ids(done.rows), ids(done.late)], [['a', 'a1', 'b', 'b0', 'z', 'z1'], []]);
  // 다시 받은 목록에 아직 없어도 다 받기 전까지는 보이고, 다 받았는데 없으면 지워진 것이다.
  assert.deepEqual(ids(commentSections([c('a', 1)], [c('z', 9)], true).late), ['z']);
  assert.deepEqual(ids(commentSections([c('a', 1)], [c('z', 9)], false).rows), ['a']);
});

test('postFailure·boardListFailure: 보여 준 것이 있으면 연결 끊김으로는 치우지 않는다', () => {
  const http = (status, code) => Object.assign(new Error('x'), { status, code });
  assert.equal(postFailure(null, false), null);
  assert.equal(postFailure(new Error('offline'), false), 'error');
  assert.equal(postFailure(new Error('offline'), true), null);
  assert.equal(postFailure(http(404), true), 'gone');
  assert.equal(postFailure(http(403, 'member_only'), true), 'member_only');
  assert.equal(boardListFailure(new Error('offline'), true), null);
  assert.equal(boardListFailure(new Error('offline'), false), 'other');
  assert.equal(boardListFailure(http(403, 'member_only'), true), 'member_only');
});

test('withReplyTo: 답글에 답할 때만 @이름을 넣고, 바꾸거나 뺄 때 쓰던 글은 건드리지 않는다', () => {
  const c = (name, parent = 'a') => ({ id: name, post_id: 'p', body: 'b', created_at: '2026-12-23T00:00:00Z', author_name: name, parent_comment_id: parent });
  const typed = (composer, draft) => ({ ...composer, draft });

  assert.equal(withReplyTo(EMPTY_COMPOSER, c('달빛', null)).draft, '');
  const seoa = withReplyTo(EMPTY_COMPOSER, c('서아'));
  assert.equal(seoa.draft, '@서아 ');
  assert.equal(hasCommentText(seoa), false);
  assert.equal(hasCommentText(typed(seoa, '@서아')), false);
  assert.equal(hasCommentText(typed(seoa, '@서아 네')), true);

  // @이름 앞뒤에 쓴 글은 그대로다.
  assert.equal(withReplyTo(typed(seoa, '앗 @서아 네'), c('민재')).draft, '앗 @민재 네');
  assert.equal(withReplyTo(typed(seoa, '@서아'), c('민재')).draft, '@민재 ');
  assert.equal(withReplyTo(typed(seoa, '@서아 네'), c('달빛', null)).draft, '네');
  assert.equal(withReplyTo(typed(seoa, '@서아 네'), null).draft, '네');
  // 사용자가 @이름을 직접 지웠으면 취소해도 글이 줄지 않는다.
  assert.equal(withReplyTo(typed(seoa, '네'), null).draft, '네');
  // 입력칸이 받지 않는 글자는 이름에서도 뺀다.
  assert.equal(withReplyTo(EMPTY_COMPOSER, c('서\u200b아')).draft, '@서아 ');
  // 이름까지 넣으면 넘칠 때는 쓰던 글을 자르지 않고 이름을 넣지 않는다.
  const long = '가'.repeat(999);
  assert.deepEqual(withReplyTo(typed(EMPTY_COMPOSER, long), c('서아')), { draft: long, replyTo: c('서아'), mention: '' });
});

test('제목 없는 글은 본문 첫 부분으로 알아본다', () => {
  assert.equal(hasPostTitle({ title: '' }), false);
  assert.equal(hasPostTitle({ title: '  ' }), false);
  assert.equal(hasPostTitle({ title: null }), false);
  assert.equal(hasPostTitle({ title: '제목' }), true);
  assert.equal(postHeading({ title: '제목', body: '내용' }), '제목');
  assert.equal(postHeading({ title: '', body: '첫 줄\n둘째 줄' }), '첫 줄 둘째 줄');
  assert.equal(postHeading({ title: null, body: '한 줄' }), '한 줄');
});

test('글 익명 미리 표시: 켜면 「익명」, 끄면 프로필 이름', () => {
  assert.deepEqual(postAnonymousPreview(true), { kind: 'name', name: '익명' });
  assert.deepEqual(postAnonymousPreview(false), { kind: 'real' });
});

test('댓글 익명 미리 표시는 서버가 붙이는 이름과 같은 규칙이다', () => {
  const others = { anonymous: false, is_mine: false };
  const myAnonPost = { anonymous: true, is_mine: true };
  assert.deepEqual(commentAnonymousPreview(false, others, []), { kind: 'real' });
  // 내 익명 글에 익명으로 달면 「글쓴이」
  assert.deepEqual(commentAnonymousPreview(true, myAnonPost, []), { kind: 'name', name: '글쓴이' });
  // 이 글에 이미 익명으로 단 적이 있으면 그때 이름 그대로
  const mineEarlier = { id: 'c', post_id: 'p', body: 'b', created_at: 't', anonymous: true, is_mine: true, author_name: '익명2' };
  assert.deepEqual(commentAnonymousPreview(true, others, [mineEarlier]), { kind: 'name', name: '익명2' });
  // 남의 익명 댓글이나 내 실명 댓글은 번호를 정하지 않는다
  const otherAnon = { ...mineEarlier, is_mine: false };
  const mineNamed = { ...mineEarlier, anonymous: false };
  assert.deepEqual(commentAnonymousPreview(true, others, [otherAnon, mineNamed]), { kind: 'numbered' });
});
