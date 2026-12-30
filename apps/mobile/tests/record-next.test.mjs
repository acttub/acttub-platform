import assert from 'node:assert/strict';
import test from 'node:test';

import { afterRecording } from '../lib/practice/record-next.ts';

test('챌린지는 대사를 정했으면 올리기로, 아직이면 대사 고르기로 바로 간다', () => {
  assert.deepEqual(afterRecording('challenge', { challengeId: 'c1', line: '가지 마', work: '승강장' }), {
    kind: 'leave',
    to: { pathname: '/challenge-upload', params: { challengeId: 'c1', line: '가지 마', work: '승강장' } },
  });
  assert.deepEqual(afterRecording('challenge', { challengeId: 'c1' }).to.params, { challengeId: 'c1', line: '', work: '' });
  assert.deepEqual(afterRecording('challenge', {}), { kind: 'leave', to: '/line-pick' });
});

test('코칭 촬영은 새 연습 화면에서 왔으면 그 화면으로 돌아가고, 아니면 새로 연다', () => {
  assert.deepEqual(afterRecording('ai', {}), { kind: 'coach', to: null });
  assert.deepEqual(afterRecording('ai', { opensUpload: true }), { kind: 'coach', to: '/upload' });
});

test('장면 촬영은 대본이 있을 때만 결과 화면으로 간다', () => {
  assert.deepEqual(afterRecording('scene', { scriptId: 's1' }), { kind: 'scene', scriptId: 's1' });
  assert.deepEqual(afterRecording('scene', {}), { kind: 'leave', to: null });
});

test('기본 촬영은 보관하고 돌아가고, 용도를 모르면 그냥 돌아간다', () => {
  assert.deepEqual(afterRecording('plain', {}), { kind: 'plain' });
  assert.deepEqual(afterRecording(undefined, {}), { kind: 'leave', to: null });
});
