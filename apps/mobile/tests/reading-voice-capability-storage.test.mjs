import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { installGlobalStorage } from './helpers/global-require-storage.mjs';

const state = installGlobalStorage();
const capability = await import('../lib/reading/voice-capability.ts');
const { APP_VOICE_UNSUPPORTED_KEY: UNSUPPORTED, MODEL_LOAD_STARTED_KEY: STARTED, MODEL_LOAD_FAILURES_KEY: FAILURES } = capability;

beforeEach(async () => {
  state.broken = false;
  await capability.markModelLoadEnded('ready');
  state.items.clear();
});

/** 불러오는 중에 앱이 꺼졌다 켜졌다 — 시작 표시만 남아 있다. */
const diedWhileLoading = () => state.items.set(STARTED, '1');

test('기기 저장소의 표시로 앱 목소리를 쓸 수 있는지 읽고 남긴다', async () => {
  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: false });

  await capability.markModelLoadStarted();
  assert.equal(state.items.get(STARTED), '1');
  await capability.markModelLoadEnded('ready');
  assert.equal(state.items.size, 0);

  diedWhileLoading();
  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: false });
  diedWhileLoading();
  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: true, noticed: false });
  assert.deepEqual([...state.items.keys()], [UNSUPPORTED]);

  await capability.markAppVoiceNoticed();
  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: true, noticed: true });
});

test('두 화면이 함께 읽어도 한 번 꺼진 것을 두 번으로 세지 않는다', async () => {
  diedWhileLoading();
  assert.deepEqual(await Promise.all([capability.readAppVoiceSupport(), capability.readAppVoiceSupport()]), [
    { unsupported: false },
    { unsupported: false },
  ]);
  assert.equal(state.items.get(FAILURES), '1');
});

test('불러오는 중에 화면을 나갔다 다시 들어온 것은 꺼진 것이 아니다', async () => {
  await capability.markModelLoadStarted();
  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: false });
  assert.equal(state.items.has(FAILURES), false);
});

test('저장소를 못 쓰면 쓸 수 있는 것으로 보고 표시 남기기는 조용히 넘어간다', async () => {
  state.broken = true;

  assert.deepEqual(await capability.readAppVoiceSupport(), { unsupported: false });
  await capability.markModelLoadStarted();
  assert.equal(await capability.markModelLoadEnded('broken'), false);
  await capability.markAppVoiceNoticed();
  assert.equal(state.items.size, 0);
});
