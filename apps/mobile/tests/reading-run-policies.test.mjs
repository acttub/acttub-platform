import assert from 'node:assert/strict';
import test from 'node:test';

import { memoryStorage as deviceMemory, stubModules } from './helpers/stub-modules.mjs';

import { AUTO_ADVANCE_TIP_KEY, hideAutoAdvanceTip, isAutoAdvanceTipHidden } from '../lib/reading/guide-flag.ts';
stubModules({ '../device-storage.ts': 'export const deviceStorage = () => globalThis.voiceStorage;' });
globalThis.require = (id) => {
  assert.equal(id, 'expo-constants');
  return { default: { expoConfig: { version: '1.2.2' } } };
};
const {
  APP_VOICE_UNSUPPORTED_KEY,
  MODEL_LOAD_STARTED_KEY,
  choosePartnerVoice,
  markAppVoiceNoticed,
  markModelLoadEnded,
  markModelLoadStarted,
  readAppVoiceSupport,
  voiceSupportsLocale,
} = await import('../lib/reading/voice-capability.ts');

function memoryStorage() {
  const items = new Map();
  return {
    items,
    getItem: async (k) => items.get(k) ?? null,
    setItem: async (k, v) => void items.set(k, v),
    removeItem: async (k) => void items.delete(k),
  };
}

test('reading.session: 자동 넘김 안내 팝업(R9.8)은 「다시 보지 않기」 전까지 회차마다 뜬다', async () => {
  const storage = memoryStorage();
  assert.equal(await isAutoAdvanceTipHidden(storage), false);
  assert.equal(await isAutoAdvanceTipHidden(storage), false, '[확인]은 아무것도 남기지 않아 다음 회차에도 뜬다');
  await hideAutoAdvanceTip(storage);
  assert.equal(await isAutoAdvanceTipHidden(storage), true);
  assert.equal(storage.items.get(AUTO_ADVANCE_TIP_KEY), '1');
  assert.ok(AUTO_ADVANCE_TIP_KEY.startsWith('acttub.'));
});

test('reading.cast: 모델을 두 번 이어서 못 올려야 못 쓰는 기기로 굳히고, 안내는 한 번만', async () => {
  globalThis.voiceStorage = deviceMemory();
  assert.equal(await markModelLoadEnded('broken'), false);
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: false });
  assert.equal(await markModelLoadEnded('broken'), true);
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: true, noticed: false });
  await markAppVoiceNoticed();
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: true, noticed: true });
});

test('reading.cast: 불러오는 중에 앱이 꺼진 것도 어긋난 것으로 세고, 그사이 한 번이라도 다 올리면 처음부터 센다', async () => {
  const storage = globalThis.voiceStorage = deviceMemory();
  storage.values.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: false });
  assert.equal(storage.values.has(MODEL_LOAD_STARTED_KEY), false, '센 표시는 지운다');
  await markModelLoadStarted();
  await markModelLoadEnded('ready');
  storage.values.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: false });
  storage.values.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(), { unsupported: true, noticed: false });
});

test('reading.cast: 네트워크·저장 공간으로 그만둔 불러오기는 세지 않는다', async () => {
  globalThis.voiceStorage = deviceMemory();
  for (let i = 0; i < 3; i++) {
    await markModelLoadStarted();
    assert.equal(await markModelLoadEnded('stopped'), false);
    assert.deepEqual(await readAppVoiceSupport(), { unsupported: false });
  }
});

test('reading.cast: 앱 버전이 바뀌면(버전 없이 남은 옛 표시도) 한 번 다시 해 보고, 또 어긋나면 바로 굳힌다', async () => {
  const storage = globalThis.voiceStorage = deviceMemory();
  for (const old of ['1', 'noticed', '1@1.2.1', 'noticed@1.2.1']) {
    storage.values.set(APP_VOICE_UNSUPPORTED_KEY, old);
    assert.deepEqual(await readAppVoiceSupport(), { unsupported: false }, old);
    assert.equal(await markModelLoadEnded('broken'), true, old);
    assert.deepEqual(await readAppVoiceSupport(), { unsupported: true, noticed: false }, old);
  }
});

test('reading.cast: 상대 목소리는 고품질 → 앱 목소리 → 기기 기본 목소리 → 글로 보기 순이다', () => {
  assert.equal(choosePartnerVoice({ cloud: true, appVoice: true, deviceVoice: true }), 'cloud');
  assert.equal(choosePartnerVoice({ cloud: false, appVoice: true, deviceVoice: true }), 'supertonic');
  assert.equal(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice: true }), 'device_voice');
  assert.equal(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice: false }), 'text_only');
});

test('reading.cast: 기기 음성은 말의 첫 조각으로 맞추고 빈 목록은 있는 것으로 본다', () => {
  assert.equal(voiceSupportsLocale([{ language: 'ko-KR' }, { language: 'en-US' }], 'ko-KR'), true);
  assert.equal(voiceSupportsLocale([{ language: 'ko_KR' }], 'ko-KR'), true);
  assert.equal(voiceSupportsLocale([{ language: 'en-US' }, { language: 'ja-JP' }], 'ko-KR'), false);
  assert.equal(voiceSupportsLocale([], 'ko-KR'), true);
});
