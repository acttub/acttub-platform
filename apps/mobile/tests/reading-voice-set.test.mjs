import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { beforeEach, test } from 'node:test';

import { saveLanguagePreference } from '../lib/i18n.ts';
import {
  _resetVoiceSet,
  deviceStyleOf,
  lastVoiceSet,
  parseVoiceSet,
  rememberVoiceSet,
  sampleUri,
  slotOf,
  slotsOf,
  voiceLabel,
  voiceSetFor,
} from '../lib/reading/voice-set.ts';

const SERVER_FILE = new URL('../../api/src/main/resources/reading/voice-sets.json', import.meta.url);

beforeEach(() => _resetVoiceSet());

const slots = (g, style = (n) => `${g}${n}`) =>
  [1, 2, 3, 4, 5].map((n) => ({ preset: `${g}${n}`, name: { ko: `${g}${n} 이름`, en: `${g}${n} name` }, sample_url: `/s/${g}${n}.mp3`, device_style: style(n) }));
const serverSet = (over = {}) => ({ engine: 'cloud', female: slots('F'), male: slots('M'), ...over });

test('앱에 넣어 둔 목록은 서버 voice-sets.json 과 같다 — 한쪽만 고치면 여기서 걸린다', () => {
  const server = JSON.parse(readFileSync(SERVER_FILE, 'utf8'));
  assert.deepEqual(Object.keys(server).sort(), ['device', 'gemini', 's3-pro']);
  // 서버는 엔진마다 고품질 목록을 두고, 넣어 둔 고품질 목록은 gemini 의 사본이다(cast.md 「목소리 목록」).
  for (const [engine, list] of [['cloud', 'gemini'], ['device', 'device']]) {
    const { female, male } = voiceSetFor(engine);
    assert.deepEqual({ female, male }, server[list], engine);
  }
});

test('R3 메뉴는 목록 순서다 — 고품질 목소리도 느낌을 말하는 이름이다(cast.md 검증)', () => {
  const names = (engine, gender) => slotsOf(voiceSetFor(engine), gender).map((s) => voiceLabel(voiceSetFor(engine), s.preset));
  assert.deepEqual(names('device', 'f'), ['부드러운', '명랑한', '단정한', '밝은', '차분한']);
  assert.deepEqual(names('device', 'm'), ['따뜻한', '밝은', '묵직한', '담백한', '활기찬']);
  assert.deepEqual(names('cloud', 'f'), ['부드러운', '명랑한', '단정한', '밝은', '차분한']);
  assert.deepEqual(names('cloud', 'm'), ['따뜻한', '밝은', '묵직한', '담백한', '활기찬']);
  assert.deepEqual(slotsOf(voiceSetFor('cloud'), 'f').map((s) => s.preset), ['F2', 'F3', 'F1', 'F4', 'F5']);
  assert.deepEqual(slotsOf(voiceSetFor('cloud'), 'm').map((s) => s.preset), ['M5', 'M2', 'M3', 'M1', 'M4']);
});

test('서버 목록을 받으면 같은 엔진에서는 그 목록을, 다른 엔진에서는 넣어 둔 목록을 쓴다', () => {
  assert.equal(lastVoiceSet().engine, 'device', '받은 적이 없으면 넣어 둔 기기 목록으로 그린다');
  rememberVoiceSet(serverSet());
  assert.equal(voiceLabel(voiceSetFor('cloud'), 'F1'), 'F1 이름');
  assert.equal(voiceLabel(lastVoiceSet(), 'F1'), 'F1 이름');
  assert.equal(voiceLabel(voiceSetFor('device'), 'F1'), '부드러운');
});

test('옛 서버(목록 없음)·모양이 틀린 목록은 무시하고 전에 받은 것을 그대로 둔다', () => {
  rememberVoiceSet(serverSet());
  rememberVoiceSet(undefined);
  rememberVoiceSet({ engine: 'device', female: slots('F').slice(0, 4), male: slots('M') });
  assert.equal(lastVoiceSet().engine, 'cloud');
  assert.equal(voiceLabel(voiceSetFor('device'), 'M1'), '따뜻한');
});

test('목록 모양 검사 — 성별마다 그 성별 자리 다섯이 하나씩, 이름(ko)·샘플·스타일이 있어야 한다', () => {
  assert.deepEqual(parseVoiceSet(serverSet()), serverSet());
  const swapped = slots('F');
  swapped[0] = { ...swapped[0], preset: 'M1' };
  const dup = slots('M');
  dup[4] = { ...dup[4], preset: 'M1' };
  for (const [why, value] of [
    ['없음', undefined],
    ['배열', []],
    ['모르는 엔진', serverSet({ engine: 'gemini' })],
    ['자리 넷', serverSet({ female: slots('F').slice(0, 4) })],
    ['다른 성별 자리', serverSet({ female: swapped })],
    ['겹친 자리', serverSet({ male: dup })],
    ['샘플 없음', serverSet({ male: slots('M').map((s) => ({ ...s, sample_url: '' })) })],
    ['스타일 없음', serverSet({ male: slots('M').map(({ device_style, ...s }) => s) })],
    ['이름 없음', serverSet({ female: slots('F').map((s) => ({ ...s, name: { ko: ' ', en: 'x' } })) })],
    ['이름이 글자', serverSet({ female: slots('F').map((s) => ({ ...s, name: '부드러운' })) })],
    ['영어 이름이 숫자', serverSet({ female: slots('F').map((s) => ({ ...s, name: { ko: '가', en: 1 } })) })],
  ]) {
    assert.equal(parseVoiceSet(value), null, why);
  }
  const extra = parseVoiceSet(serverSet({ female: slots('F').map((s) => ({ ...s, pitch: 1.2, name: { ko: s.name.ko } })) }));
  assert.deepEqual(extra.female[0], { preset: 'F1', name: { ko: 'F1 이름' }, sample_url: '/s/F1.mp3', device_style: 'F1' }, '모르는 칸은 버리고 영어 이름은 없어도 된다');
});

test('기기 스타일은 받은 목록의 그 자리 값, 없으면 넣어 둔 기기 목록 값이고 자리가 아니면 그 이름 그대로다', () => {
  assert.equal(deviceStyleOf('M1'), 'M4', '남자 자리 1은 Supertonic M4(cast.md 검증)');
  assert.equal(deviceStyleOf('F1'), 'F1');
  assert.equal(deviceStyleOf('F3'), 'F5');
  assert.equal(deviceStyleOf('ELEVEN'), 'ELEVEN');
  rememberVoiceSet(serverSet({ male: slots('M', (n) => `M${6 - n}`) }));
  assert.equal(deviceStyleOf('M1'), 'M5');
  assert.equal(deviceStyleOf('F3'), 'F3');
});

test('이름은 앱 언어로 보이고 영어 이름이 없으면 한국어, 목록에 없는 값은 그대로, 값이 없으면 「-」다', async () => {
  const set = voiceSetFor('device');
  assert.equal(voiceLabel(set, 'M1'), '따뜻한');
  assert.equal(voiceLabel(set, 'ELEVEN'), 'ELEVEN');
  assert.equal(voiceLabel(set, null), '-');
  const noEnglish = parseVoiceSet(serverSet({ female: slots('F').map((s) => ({ ...s, name: { ko: s.name.ko } })) }));

  globalThis.require = () => ({ setItemAsync: async () => undefined, deleteItemAsync: async () => undefined });
  try {
    await saveLanguagePreference('en');
    assert.equal(voiceLabel(set, 'M1'), 'Warm');
    assert.equal(voiceLabel(noEnglish, 'F2'), 'F2 이름');
  } finally {
    await saveLanguagePreference('ko');
    delete globalThis.require;
  }
});

test('샘플 주소는 API 주소 기준으로 풀고, 절대 주소면 그대로 쓴다', () => {
  const sample = slotOf(voiceSetFor('device'), 'M1').sample_url;
  assert.equal(sampleUri(sample, 'https://dev.acttub.com'), 'https://dev.acttub.com/v2/public/reading/voice-samples/supertonic-M4.mp3');
  assert.equal(sampleUri('v2/x.mp3', 'http://localhost:8080/'), 'http://localhost:8080/v2/x.mp3');
  assert.equal(sampleUri('https://cdn.acttub.com/x.mp3', 'https://dev.acttub.com'), 'https://cdn.acttub.com/x.mp3');
  assert.equal(slotOf(voiceSetFor('device'), 'ELEVEN'), undefined);
});
