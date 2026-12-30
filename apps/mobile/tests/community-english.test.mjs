import assert from 'node:assert/strict';
import { test } from 'node:test';

// 영어 기기의 게시판 익명 이름(SOMA-1305) — 서버는 「글쓴이」·「익명」·「익명N」을 준다. 이 파일은 기기 언어를 영어로 두고 모듈을 읽는다.
globalThis.require = (name) => {
  if (name === 'expo-secure-store') return { getItem: () => null, setItemAsync: async () => {}, deleteItemAsync: async () => {} };
  if (name === 'expo-localization') return { getLocales: () => [{ languageCode: 'en' }] };
  throw new Error(`unexpected ${name}`);
};
const { commentAnonymousPreview, displayName, postAnonymousPreview } = await import('../lib/community.ts');

const mine = (author_name) => ({ id: 'c', post_id: 'p', body: 'b', created_at: 't', anonymous: true, is_mine: true, author_name });

test('영어 기기: 익명 글의 미리보기 이름과 올린 뒤 이름이 같다', () => {
  assert.deepEqual(postAnonymousPreview(true), { kind: 'name', name: 'Anonymous' });
  assert.equal(displayName({ anonymous: true, author_name: '익명' }), 'Anonymous');
});

test('영어 기기: 익명 댓글의 미리보기 이름과 올린 뒤 이름이 같다', () => {
  assert.deepEqual(commentAnonymousPreview(true, { anonymous: true, is_mine: true }, []), { kind: 'name', name: 'Author' });
  assert.equal(displayName(mine('글쓴이')), 'Author');
  assert.equal(displayName(mine('익명12')), 'Anonymous 12');
  assert.deepEqual(commentAnonymousPreview(true, { anonymous: false, is_mine: false }, [mine('익명12')]), {
    kind: 'name',
    name: 'Anonymous 12',
  });
});

test('영어 기기: 실명이 「익명」이거나 모르는 익명 이름이면 받은 그대로 둔다', () => {
  assert.equal(displayName({ anonymous: false, author_name: '익명' }), '익명');
  assert.equal(displayName({ anonymous: true, author_name: '새 이름' }), '새 이름');
});
