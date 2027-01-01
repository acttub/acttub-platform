import assert from 'node:assert/strict';
import { test } from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

globalThis.__videoMemory = { os: 'android' };
stubModules({ 'react-native': 'export const Platform = { get OS() { return globalThis.__videoMemory.os; } };' });
const { fullVideoBuffer, limitVideoBuffer, nextVideoBuffer } = await import('../lib/video-memory.ts');

test('안드로이드에서만 영상 버퍼를 줄인다', () => {
  const android = { bufferOptions: {} };
  limitVideoBuffer(android);
  assert.deepEqual(android.bufferOptions, { preferredForwardBufferDuration: 10, minBufferForPlayback: 2, maxBufferBytes: 10_485_760 });

  globalThis.__videoMemory.os = 'ios';
  const ios = { bufferOptions: { untouched: true } };
  limitVideoBuffer(ios);
  assert.deepEqual(ios.bufferOptions, { untouched: true });
});

test('넘겨 볼 다음 영상은 앞부분만 받아 두고, 보기 시작하면 원래 양으로 되돌린다', () => {
  for (const [os, full] of [
    ['android', { preferredForwardBufferDuration: 10, minBufferForPlayback: 2, maxBufferBytes: 10_485_760 }],
    // iOS 는 0 이면 시스템이 정한다.
    ['ios', { preferredForwardBufferDuration: 0 }],
  ]) {
    globalThis.__videoMemory.os = os;
    const player = { bufferOptions: {} };
    nextVideoBuffer(player);
    assert.deepEqual(player.bufferOptions, { preferredForwardBufferDuration: 3, minBufferForPlayback: 1, maxBufferBytes: 2_097_152 });
    fullVideoBuffer(player);
    assert.deepEqual(player.bufferOptions, full);
  }
});
