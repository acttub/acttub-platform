import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { PROMPT_VOICE_KEY, loadPromptVoice, savePromptVoice } from '../lib/practice/scene-prompt.ts';

const memory = () => {
  const map = new Map();
  return { getItem: async (k) => map.get(k) ?? null, setItem: async (k, v) => void map.set(k, v), map };
};

test('「말하면 넘기기」는 기본 꺼짐이고 켬·끔을 기기에 기억한다', async () => {
  const store = memory();
  assert.equal(await loadPromptVoice(store), false);
  await savePromptVoice(true, store);
  assert.equal(store.map.get(PROMPT_VOICE_KEY), 'on');
  assert.equal(await loadPromptVoice(store), true);
  await savePromptVoice(false, store);
  assert.equal(await loadPromptVoice(store), false);
  // 저장소가 없거나 읽기가 실패해도 꺼짐
  assert.equal(await loadPromptVoice(null), false);
  assert.equal(await loadPromptVoice({ getItem: async () => { throw new Error('x'); }, setItem: async () => {} }), false);
});

test('녹화 중 인식기는 녹음 파일을 남기지 않고 iOS 녹화 세션을 끊지 않는 값으로 켠다', () => {
  const src = readFileSync(new URL('../hooks/use-prompt-voice.ts', import.meta.url), 'utf8');
  assert.doesNotMatch(src, /recordingOptions/);
  assert.doesNotMatch(src, /restorePlaybackAudio/);
  assert.match(src, /categoryOptions: \['defaultToSpeaker', 'mixWithOthers'\]/);
  assert.match(src, /mode: 'videoRecording'/);
});
