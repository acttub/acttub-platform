import { currentLanguage } from '../i18n.ts';
import { genderOfVoice, isKnownPreset, type VoiceGender, type VoicePreset } from './voices.ts';

/**
 * 목소리 목록(reading.cast 「목소리 목록」). 자리(F1~F5·M1~M5)마다 화면에 보일 이름, 미리 듣기 샘플, 기기 목소리 모델로 읽을 때의
 * Supertonic 스타일을 둔다. 서버가 상태 응답(`GET /v2/reading/voice/status`)의 `voices`로 그 사람이 들을 엔진의 목록을 주고,
 * 앱은 받은 목록을 기억해 쓴다. 못 받았거나(네트워크·옛 서버) 모양이 틀리면 아래에 넣어 둔 같은 자료를 쓴다.
 * 목록 순서가 R3 메뉴 순서다. 자동 배정·추천은 엔진과 상관없이 자리 번호 순서다(voices.ts).
 */
export type VoiceEngine = 'cloud' | 'device';

export type VoiceSlot = {
  preset: VoicePreset;
  name: { ko: string; en?: string };
  /** 서버 기준 상대 경로(`/v2/public/...`)거나 절대 주소. 로그인·앱 판 헤더 없이 받는다. */
  sample_url: string;
  device_style: string;
};

export type VoiceSet = { engine: VoiceEngine; female: VoiceSlot[]; male: VoiceSlot[] };

const SAMPLE_PATH = '/v2/public/reading/voice-samples/';
const slot = (preset: VoicePreset, ko: string, en: string, file: string, device_style: string): VoiceSlot => ({
  preset,
  name: { ko, en },
  sample_url: SAMPLE_PATH + file,
  device_style,
});

const BUILT_IN: Record<VoiceEngine, Omit<VoiceSet, 'engine'>> = {
  cloud: {
    female: [
      slot('F2', '부드러운', 'Gentle', 'gemini-aoede.m4a', 'F2'),
      slot('F3', '명랑한', 'Cheerful', 'gemini-leda.m4a', 'F5'),
      slot('F1', '단정한', 'Composed', 'gemini-kore.m4a', 'F1'),
      slot('F4', '밝은', 'Bright', 'gemini-zephyr.m4a', 'F4'),
      slot('F5', '차분한', 'Calm', 'gemini-callirrhoe.m4a', 'F3'),
    ],
    male: [
      slot('M5', '따뜻한', 'Warm', 'gemini-enceladus.m4a', 'M3'),
      slot('M2', '밝은', 'Bright', 'gemini-puck.m4a', 'M1'),
      slot('M3', '묵직한', 'Deep', 'gemini-orus.m4a', 'M5'),
      slot('M1', '담백한', 'Clean', 'gemini-charon.m4a', 'M4'),
      slot('M4', '활기찬', 'Lively', 'gemini-fenrir.m4a', 'M2'),
    ],
  },
  device: {
    female: [
      slot('F1', '부드러운', 'Gentle', 'supertonic-F1.mp3', 'F1'),
      slot('F2', '명랑한', 'Cheerful', 'supertonic-F2.mp3', 'F2'),
      slot('F3', '단정한', 'Composed', 'supertonic-F5.mp3', 'F5'),
      slot('F4', '밝은', 'Bright', 'supertonic-F4.mp3', 'F4'),
      slot('F5', '차분한', 'Calm', 'supertonic-F3.mp3', 'F3'),
    ],
    male: [
      slot('M1', '따뜻한', 'Warm', 'supertonic-M4.mp3', 'M4'),
      slot('M2', '밝은', 'Bright', 'supertonic-M1.mp3', 'M1'),
      slot('M3', '묵직한', 'Deep', 'supertonic-M5.mp3', 'M5'),
      slot('M4', '담백한', 'Clean', 'supertonic-M2.mp3', 'M2'),
      slot('M5', '활기찬', 'Lively', 'supertonic-M3.mp3', 'M3'),
    ],
  },
};

const builtIn = (engine: VoiceEngine): VoiceSet => ({ engine, ...BUILT_IN[engine] });

const isRecord = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const nonEmpty = (v: unknown): v is string => typeof v === 'string' && v.trim().length > 0;

function parseSlots(value: unknown, gender: VoiceGender): VoiceSlot[] | null {
  if (!Array.isArray(value) || value.length !== 5) return null;
  const slots: VoiceSlot[] = [];
  for (const item of value) {
    if (!isRecord(item) || !isKnownPreset(item.preset) || genderOfVoice(item.preset) !== gender) return null;
    const { name } = item;
    if (!isRecord(name) || !nonEmpty(name.ko) || (name.en !== undefined && typeof name.en !== 'string')) return null;
    if (!nonEmpty(item.sample_url) || !nonEmpty(item.device_style)) return null;
    slots.push({
      preset: item.preset,
      name: name.en === undefined ? { ko: name.ko } : { ko: name.ko, en: name.en },
      sample_url: item.sample_url,
      device_style: item.device_style,
    });
  }
  return new Set(slots.map((s) => s.preset)).size === 5 ? slots : null;
}

/** 서버의 `voices` → 목록. 모양이 틀리면 null(받지 못한 것과 같다). */
export function parseVoiceSet(value: unknown): VoiceSet | null {
  if (!isRecord(value) || (value.engine !== 'cloud' && value.engine !== 'device')) return null;
  const female = parseSlots(value.female, 'f');
  const male = parseSlots(value.male, 'm');
  return female && male ? { engine: value.engine, female, male } : null;
}

let remembered: VoiceSet | null = null;

/** 상태 응답의 `voices`를 기억한다. 없거나 모양이 틀리면 전에 기억한 것을 그대로 둔다. */
export function rememberVoiceSet(value: unknown): void {
  remembered = parseVoiceSet(value) ?? remembered;
}

/** 엔진을 정하기 전에 그릴 목록 — 마지막에 받은 것, 없으면 넣어 둔 기기 목소리 목록. */
export function lastVoiceSet(): VoiceSet {
  return remembered ?? builtIn('device');
}

/** 그 엔진으로 들을 목록 — 같은 엔진의 받은 목록, 없으면 넣어 둔 그 엔진의 목록. */
export function voiceSetFor(engine: VoiceEngine): VoiceSet {
  return remembered?.engine === engine ? remembered : builtIn(engine);
}

export function slotsOf(set: VoiceSet, gender: VoiceGender): VoiceSlot[] {
  return gender === 'm' ? set.male : set.female;
}

export function slotOf(set: VoiceSet, preset: string): VoiceSlot | undefined {
  return [...set.female, ...set.male].find((s) => s.preset === preset);
}

/** 화면에 보일 목소리 이름(앱 언어, 영어 이름이 없으면 한국어). 목록에 없는 값은 그대로, 없으면 「-」. */
export function voiceLabel(set: VoiceSet, preset: string | null | undefined): string {
  if (!preset) return '-';
  const found = slotOf(set, preset);
  if (!found) return preset;
  return currentLanguage() === 'en' && found.name.en ? found.name.en : found.name.ko;
}

/**
 * 기기 목소리 모델로 이 자리를 읽을 스타일 — 고품질 회차에서 기기 목소리로 대신 읽는 줄도 같다. 받은 목록, 없으면 넣어 둔 기기
 * 목소리 목록의 값이다. 자리가 아닌 값은 그 이름 그대로 스타일로 본다.
 */
export function deviceStyleOf(preset: string): string {
  const found = (remembered ? slotOf(remembered, preset) : undefined) ?? slotOf(builtIn('device'), preset);
  return found?.device_style ?? preset;
}

/** 샘플 주소를 API 주소 기준으로 푼다. 절대 주소면 그대로다. */
export function sampleUri(sampleUrl: string, baseUrl: string): string {
  if (/^[a-z][a-z\d+.-]*:/i.test(sampleUrl)) return sampleUrl;
  const base = baseUrl.endsWith('/') ? baseUrl.slice(0, -1) : baseUrl;
  return sampleUrl.startsWith('/') ? base + sampleUrl : `${base}/${sampleUrl}`;
}

export function _resetVoiceSet(): void {
  remembered = null;
}
