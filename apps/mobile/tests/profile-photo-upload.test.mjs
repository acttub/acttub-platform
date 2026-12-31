import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

// 사진 고르기·압축·파일 크기·서버만 바꾸고 줄여 올리는 순서(lib/photo-upload)는 그대로 돈다.
const state = { calls: [], picked: null, compressor: true, sizes: new Map(), upload: 'uploaded', failing: null, refusals: [] };
/** `failing` 으로 정한 단계에서 던진다. */
state.step = name => { if (state.failing === name) throw Object.assign(new TypeError(`${name} failed`), { code: name }); };
globalThis.__photo = state;
globalThis.require = name => {
  if (name !== 'react-native-compressor' || !state.compressor) throw new Error(`Cannot find module '${name}'`);
  return { Image: { compress: async (uri, options) => { state.calls.push(['compress', uri, options]); state.step('compress'); return 'file:///cache/small.jpg'; } } };
};
stubModules({
  'expo-image-picker': `const s = globalThis.__photo;
    export const launchImageLibraryAsync = async options => { s.calls.push(['pick', options]); return s.picked; };`,
  'expo-file-system/legacy': `const s = globalThis.__photo;
    export const getInfoAsync = async uri => { s.step('size'); return s.sizes.has(uri) ? { exists: true, size: s.sizes.get(uri) } : { exists: false }; };`,
  '@/lib/account-files': `const s = globalThis.__photo;
    export const trackTemporaryDeviceFile = async uri => { s.calls.push(['track', uri]); s.step('files'); };
    export const discardDeviceFiles = async uris => { s.calls.push(['discard', uris]); s.step('files'); };`,
  '@/lib/api': `const s = globalThis.__photo;
    export const api = {
      createProfilePhotoIntent: async input => { s.calls.push(['profileIntent', input]); s.step('intent'); return { upload_url: 'https://s3.test/p', expires_at: 'x' }; },
      completeProfilePhoto: async () => { s.calls.push(['profileComplete']); s.step('complete'); const refused = s.refusals.shift(); if (refused) throw refused; return { id: 'me', photo_url: 'https://cdn/p.jpg' }; },
      createPortfolioPhotoIntent: async input => { s.calls.push(['portfolioIntent', input]); s.step('portfolio_photo_limit_exceeded'); return { upload_url: 'https://s3.test/f', expires_at: 'x', photo_id: 'ph-1' }; },
      completePortfolioPhoto: async id => { s.calls.push(['portfolioComplete', id]); return { photos: [{ id }] }; },
      startUploadToUrl: (url, uri, type) => { s.calls.push(['put', url, uri, type]); return { result: (async () => { s.step('put'); return { kind: s.upload }; })() }; },
      deleteProfilePhoto: async () => { s.calls.push(['deletePhoto']); },
      me: async () => ({ id: 'me', photo_url: null }),
    };`,
});

const photo = await import('../lib/profile-photo-upload.ts');
const { ApiError } = await import('../lib/api-request.ts');
const SHRINK = { compressionMethod: 'manual', maxWidth: 2048, maxHeight: 2048, output: 'jpg', quality: 0.85 };
const asset = uri => ({ canceled: false, assets: [{ uri }] });

beforeEach(() => {
  Object.assign(state, { calls: [], picked: asset('file:///cache/picked.jpg'), compressor: true, upload: 'uploaded', failing: null, refusals: [] });
  state.sizes = new Map([['file:///cache/small.jpg', 210_000]]);
});

test('프로필 사진은 정사각으로 골라 줄인 JPEG 로 올리고 고른·줄인 파일을 지운다', async () => {
  assert.deepEqual(await photo.pickAndUploadProfilePhoto(), { id: 'me', photo_url: 'https://cdn/p.jpg' });
  assert.deepEqual(state.calls, [
    ['pick', { mediaTypes: ['images'], allowsEditing: true, aspect: [1, 1], quality: 1 }],
    ['track', 'file:///cache/picked.jpg'],
    ['compress', 'file:///cache/picked.jpg', SHRINK],
    ['track', 'file:///cache/small.jpg'],
    ['profileIntent', { content_type: 'image/jpeg', size_bytes: 210_000 }],
    ['put', 'https://s3.test/p', 'file:///cache/small.jpg', 'image/jpeg'],
    ['profileComplete'],
    ['discard', ['file:///cache/small.jpg', 'file:///cache/picked.jpg']],
  ]);
});

test('포트폴리오 사진은 비율을 그대로 두고 줄여 올린 뒤 받은 photo_id 로 끝낸다', async () => {
  assert.deepEqual(await photo.pickAndUploadPortfolioPhoto(), { photos: [{ id: 'ph-1' }] });
  assert.deepEqual(state.calls.filter(([name]) => name !== 'track' && name !== 'discard'), [
    ['pick', { mediaTypes: ['images'], allowsEditing: false, quality: 1 }],
    ['compress', 'file:///cache/picked.jpg', SHRINK],
    ['portfolioIntent', { content_type: 'image/jpeg', size_bytes: 210_000 }],
    ['put', 'https://s3.test/f', 'file:///cache/small.jpg', 'image/jpeg'],
    ['portfolioComplete', 'ph-1'],
  ]);
});

test('열한 번째 포트폴리오 사진이라 주소를 못 받으면 아무것도 올리지 않는다', async () => {
  state.failing = 'portfolio_photo_limit_exceeded';
  await assert.rejects(photo.pickAndUploadPortfolioPhoto(), { code: 'portfolio_photo_limit_exceeded' });
  assert.ok(!state.calls.some(([name]) => name === 'put' || name === 'portfolioComplete'));
});

test('account.withdraw: 어느 단계에서 실패해도 줄인 파일과 고른 사진의 복사본을 지우고, 그 뒤 단계는 하지 않는다', async () => {
  const steps = ['size', 'intent', 'put', 'complete'];
  for (const [i, failing] of steps.entries()) {
    Object.assign(state, { calls: [], failing });
    await assert.rejects(photo.pickAndUploadProfilePhoto(), { code: failing });
    assert.deepEqual(state.calls.at(-1), ['discard', ['file:///cache/small.jpg', 'file:///cache/picked.jpg']], failing);
    const after = { intent: 'profileIntent', put: 'put', complete: 'profileComplete' };
    for (const later of steps.slice(i + 1)) assert.ok(!state.calls.some(([name]) => name === after[later]), `${failing} → ${later}`);
  }
});

test('서버의 사진 확인이 밀리면 올린 사진은 그대로 두고 확인만 한 번 더 부른다. 또 밀리면 그 까닭으로 끝낸다', async () => {
  const busy = () => new ApiError(503, '사진 확인이 밀려 있어요.', 'photo_check_busy');
  const sent = () => state.calls.map(([name]) => name).filter(name => ['profileIntent', 'put', 'profileComplete'].includes(name));

  state.refusals = [busy()];
  assert.deepEqual(await photo.pickAndUploadProfilePhoto(), { id: 'me', photo_url: 'https://cdn/p.jpg' });
  assert.deepEqual(sent(), ['profileIntent', 'put', 'profileComplete', 'profileComplete']);

  Object.assign(state, { calls: [], refusals: [busy(), busy()] });
  await assert.rejects(photo.pickAndUploadProfilePhoto(), { code: 'photo_check_busy' });
  assert.deepEqual(sent(), ['profileIntent', 'put', 'profileComplete', 'profileComplete']);
  assert.equal(state.calls.at(-1)[0], 'discard');
});

test('account.withdraw: 줄이기가 실패해도 고른 사진의 복사본은 지운다', async () => {
  state.failing = 'compress';
  await assert.rejects(photo.pickAndUploadProfilePhoto(), { code: 'compress' });
  assert.deepEqual(state.calls.at(-1), ['discard', ['file:///cache/picked.jpg']]);
});

test('account.withdraw: 파일 정리가 실패해도 사진 올리기의 결과는 그대로다', async () => {
  state.failing = 'files';
  assert.deepEqual(await photo.pickAndUploadProfilePhoto(), { id: 'me', photo_url: 'https://cdn/p.jpg' });
});

test('고른 뒤 올리기 직전에만 onPicked 를 부른다 — 화면은 그때부터 「올리는 중」이다', async () => {
  const order = [];
  await photo.pickAndUploadPortfolioPhoto(() => order.push(state.calls.map(([name]) => name).join(',')));
  assert.deepEqual(order, ['pick']);
  state.picked = { canceled: true, assets: [] };
  let called = false;
  assert.equal(await photo.pickAndUploadProfilePhoto(() => (called = true)), null);
  assert.equal(called, false);
});

test('고르기를 취소하면 아무것도 올리지 않는다', async () => {
  state.picked = { canceled: true, assets: [] };
  assert.equal(await photo.pickAndUploadProfilePhoto(), null);
  state.picked = { canceled: false, assets: [] };
  assert.equal(await photo.pickAndUploadProfilePhoto(), null);
  assert.equal(state.calls.filter(([name]) => name !== 'pick').length, 0);
});

test('줄이는 모듈이 없는 빌드는 원본을 올리지 않고 고른 복사본을 지운다', async () => {
  state.compressor = false;
  await assert.rejects(photo.pickAndUploadProfilePhoto(), { message: '이 빌드에서는 사진을 올릴 수 없어요.' });
  assert.deepEqual(state.calls.slice(1), [['discard', ['file:///cache/picked.jpg']]]);
});

test('올리기가 끝까지 가지 않으면 실패를 알린다', async () => {
  state.upload = 'cancelled';
  await assert.rejects(photo.pickAndUploadProfilePhoto(), { message: '사진을 올리지 못했어요. 잠시 후 다시 시도해 주세요.' });
  assert.ok(!state.calls.some(([name]) => name === 'profileComplete'));
});

test('줄인 파일 크기를 못 읽으면 올리지 않는다', async () => {
  state.sizes.clear();
  await assert.rejects(photo.pickAndUploadProfilePhoto(), { message: '사진 파일을 읽지 못했어요.' });
  assert.ok(!state.calls.some(([name]) => name === 'profileIntent'));
  // 안내는 언어 파일에서 온다 — 영어 기기에 한국어가 뜨지 않는다.
  const { default: en } = await import('../locales/en.ts');
  assert.doesNotMatch(en.profileName.photoUnreadable, /[가-힣]/);
});

test('프로필 사진을 지우고 바뀐 내 계정을 돌려준다', async () => {
  assert.deepEqual(await photo.removeProfilePhoto(), { id: 'me', photo_url: null });
  assert.deepEqual(state.calls, [['deletePhoto']]);
});
