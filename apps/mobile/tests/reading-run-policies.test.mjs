import assert from 'node:assert/strict';
import test from 'node:test';

import { sttPolicy } from '../lib/reading/stt-policy.ts';
import { modelDownloadPrompt } from '../lib/reading/voice-policy.ts';
import { AUTO_ADVANCE_TIP_KEY, hideAutoAdvanceTip, isAutoAdvanceTipHidden } from '../lib/reading/guide-flag.ts';
import {
  APP_VOICE_UNSUPPORTED_KEY,
  MODEL_LOAD_STARTED_KEY,
  choosePartnerVoice,
  markAppVoiceNoticed,
  markModelLoadEnded,
  markModelLoadStarted,
  readAppVoiceSupport,
  voiceSupportsLocale,
} from '../lib/reading/voice-capability.ts';

function memoryStorage() {
  const items = new Map();
  return {
    items,
    getItem: async (k) => items.get(k) ?? null,
    setItem: async (k, v) => void items.set(k, v),
    removeItem: async (k) => void items.delete(k),
  };
}

test('reading.session: 플랫폼 STT는 쓸 수 있고 권한이 있으면 켠다 — 기기 안 인식만 요구하지 않는다(SOMA-741)', () => {
  assert.deepEqual(sttPolicy({ available: true, permission: 'granted' }), { kind: 'stt' });
  assert.deepEqual(sttPolicy({ available: true, permission: 'denied' }), { kind: 'typing', reason: 'denied' });
  assert.deepEqual(sttPolicy({ available: false, permission: 'granted' }), { kind: 'typing', reason: 'unavailable' });
});

test('reading.cast: 이동통신으로 처음 시작하면 용량 확인 팝업이 뜨고 Wi-Fi 나 이미 받은 모델이면 뜨지 않는다', () => {
  const bytes = 398_075_273;
  assert.deepEqual(modelDownloadPrompt({ assetsPresent: false, networkType: 'cellular', bytes }), { ask: true, sizeLabel: '379.6MB' });
  assert.deepEqual(modelDownloadPrompt({ assetsPresent: false, networkType: 'unknown', bytes }), { ask: true, sizeLabel: '379.6MB' });
  assert.deepEqual(modelDownloadPrompt({ assetsPresent: false, networkType: 'wifi', bytes }), { ask: false });
  assert.deepEqual(modelDownloadPrompt({ assetsPresent: true, networkType: 'cellular', bytes }), { ask: false });
});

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
  const storage = memoryStorage();
  assert.equal(await markModelLoadEnded('broken', storage, '1.2.2'), false);
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: false });
  assert.equal(await markModelLoadEnded('broken', storage, '1.2.2'), true);
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: true, noticed: false });
  await markAppVoiceNoticed(storage, '1.2.2');
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: true, noticed: true });
});

test('reading.cast: 불러오는 중에 앱이 꺼진 것도 어긋난 것으로 세고, 그사이 한 번이라도 다 올리면 처음부터 센다', async () => {
  const storage = memoryStorage();
  storage.items.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: false });
  assert.equal(storage.items.has(MODEL_LOAD_STARTED_KEY), false, '센 표시는 지운다');
  await markModelLoadStarted(storage);
  await markModelLoadEnded('ready', storage, '1.2.2');
  storage.items.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: false });
  storage.items.set(MODEL_LOAD_STARTED_KEY, '1');
  assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: true, noticed: false });
});

test('reading.cast: 네트워크·저장 공간으로 그만둔 불러오기는 세지 않는다', async () => {
  const storage = memoryStorage();
  for (let i = 0; i < 3; i++) {
    await markModelLoadStarted(storage);
    assert.equal(await markModelLoadEnded('stopped', storage, '1.2.2'), false);
    assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: false });
  }
});

test('reading.cast: 앱 버전이 바뀌면(버전 없이 남은 옛 표시도) 한 번 다시 해 보고, 또 어긋나면 바로 굳힌다', async () => {
  const storage = memoryStorage();
  for (const old of ['1', 'noticed', '1@1.2.1', 'noticed@1.2.1']) {
    storage.items.set(APP_VOICE_UNSUPPORTED_KEY, old);
    assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: false }, old);
    assert.equal(await markModelLoadEnded('broken', storage, '1.2.2'), true, old);
    assert.deepEqual(await readAppVoiceSupport(storage, '1.2.2'), { unsupported: true, noticed: false }, old);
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
