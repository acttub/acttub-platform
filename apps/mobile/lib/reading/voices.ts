/**
 * 상대역 목소리(reading.cast). 값은 목소리 자리 id(여자 F1~F5, 남자 M1~M5)이고 서버는 목록을 모른다(32자 이내 문자열이면
 * 받는다). NULL 이면 "자동"이다. 자리의 이름·샘플·기기 스타일은 목소리 목록(voice-set.ts)이 정한다.
 *
 * 읽을 목소리는 서버가 정해 `characters[].voice`로 준다(성별을 알면 그 성별의 자리 1→5, 모르면 F1·M1·F2·M2·… 순환, 고정값과 겹치지 않게).
 * 기기는 그 회차의 내 배역만 빼고 그대로 읽는다. 같은 자리를 여러 배역에 줄 수 있고, 기기가 모르는 값은 자동으로 다룬다.
 */
const VOICE_PRESETS = ['M1', 'M2', 'M3', 'M4', 'M5', 'F1', 'F2', 'F3', 'F4', 'F5'] as const;
export type VoicePreset = (typeof VOICE_PRESETS)[number];

/** 남녀가 번갈아 나오도록 섞어 둔다 — 배역 순서대로 집으면 대개 대화처럼 들린다. */
const AUTO_ROTATION: VoicePreset[] = ['F1', 'M1', 'F2', 'M2', 'F3', 'M3', 'F4', 'M4', 'F5', 'M5'];

export function isKnownPreset(value: unknown): value is VoicePreset {
  return typeof value === 'string' && (VOICE_PRESETS as readonly string[]).includes(value);
}

type VoicedCharacter = {
  id: string;
  voice_preset: string | null;
  voice: string;
  gender?: 'm' | 'f' | null;
};

export type VoiceGender = 'm' | 'f';

const SLOTS: Record<VoiceGender, VoicePreset[]> = {
  m: ['M1', 'M2', 'M3', 'M4', 'M5'],
  f: ['F1', 'F2', 'F3', 'F4', 'F5'],
};

function assign(characters: (Omit<VoicedCharacter, 'voice'>)[]): Record<string, VoicePreset> {
  const used = new Set<VoicePreset>(characters.flatMap((c) => (isKnownPreset(c.voice_preset) ? [c.voice_preset] : [])));
  // 성별 모름 배역은 성별을 아는 배역이 적은 쪽 성별로 준다 — 서버와 같다(SOMA-912).
  const count = { m: 0, f: 0 };
  for (const c of characters) if (c.gender === 'm' || c.gender === 'f') count[c.gender] += 1;
  let ptr = 0;
  const out: Record<string, VoicePreset> = {};
  for (const c of characters) {
    if (isKnownPreset(c.voice_preset)) {
      out[c.id] = c.voice_preset;
      continue;
    }
    let pick: VoicePreset;
    let gender = c.gender === 'm' || c.gender === 'f' ? c.gender : null;
    if (!gender && count.m !== count.f) {
      gender = count.m < count.f ? 'm' : 'f';
      count[gender] += 1;
    }
    if (gender) {
      pick = SLOTS[gender].find((v) => !used.has(v)) ?? SLOTS[gender][0];
    } else {
      const n = AUTO_ROTATION.length;
      const k = Array.from({ length: n }, (_, i) => i).find((i) => !used.has(AUTO_ROTATION[(ptr + i) % n]));
      if (k === undefined) {
        pick = AUTO_ROTATION[ptr % n];
        ptr += 1;
      } else {
        pick = AUTO_ROTATION[(ptr + k) % n];
        ptr += k + 1;
      }
    }
    used.add(pick);
    out[c.id] = pick;
  }
  return out;
}

/**
 * 목소리 정하기(R3)에 보일 목소리. 고친 것이 없으면 서버 값(`voice`) 그대로다. 저장 전 선택은 서버에 물을 수 없어 서버와
 * 같은 순환으로 미리 센다 — 한 배역을 고정하면 뒤 배역의 자동 목소리가 당겨진다.
 */
export function shownVoices(characters: VoicedCharacter[], chosen: Record<string, string | null>): Record<string, VoicePreset> {
  if (voiceChanges(characters, chosen).length === 0) {
    return Object.fromEntries(characters.flatMap((c) => (isKnownPreset(c.voice) ? [[c.id, c.voice]] : [])));
  }
  return assign(characters.map((c) => (c.id in chosen ? { ...c, voice_preset: chosen[c.id] } : c)));
}

/** 기기 음성 대체(expo-speech)의 높낮이. 여성 프리셋이 높다. 모르는 값은 기본 1. */
const DEVICE_PITCH: Record<VoicePreset, number> = {
  F1: 1.15,
  F2: 1.2,
  F3: 1.1,
  F4: 1.25,
  F5: 1.05,
  M1: 0.9,
  M2: 0.85,
  M3: 0.95,
  M4: 0.8,
  M5: 1.0,
};

export function devicePitchFor(preset: string): number {
  return isKnownPreset(preset) ? DEVICE_PITCH[preset] : 1;
}

/** 이 배역을 자동으로 두면 받을 목소리 — 목소리 시트의 「자동 (지금 M1)」. */
export function autoVoiceOf(
  characters: VoicedCharacter[],
  chosen: Record<string, string | null>,
  characterId: string,
): VoicePreset | undefined {
  return shownVoices(characters, { ...chosen, [characterId]: null })[characterId];
}

/** 화면에서 고른 값(배역 id → 프리셋, null=자동) 가운데 저장된 값과 다른 것만 — 목소리 정하기 [저장]이 보낸다. */
export function voiceChanges(
  characters: VoicedCharacter[],
  chosen: Record<string, string | null>,
): { id: string; voice_preset: string | null }[] {
  return characters.filter((c) => c.id in chosen && chosen[c.id] !== c.voice_preset).map((c) => ({ id: c.id, voice_preset: chosen[c.id] }));
}

export function genderOfVoice(preset: VoicePreset): VoiceGender {
  return preset.startsWith('M') ? 'm' : 'f';
}

/** R3의 추천 목소리 — 그 성별의 자리 1→5 가운데 다른 배역이 지금 R3에 보이는 목소리가 아닌 첫 자리, 다 쓰였으면 자리 1. */
export function recommendedVoice(
  characters: VoicedCharacter[],
  chosen: Record<string, string | null>,
  characterId: string,
  gender: VoiceGender,
): VoicePreset {
  const shown = shownVoices(characters, chosen);
  const taken = new Set(characters.filter((c) => c.id !== characterId).map((c) => shown[c.id]));
  return SLOTS[gender].find((v) => !taken.has(v)) ?? SLOTS[gender][0];
}

export function voiceChoice(
  characters: VoicedCharacter[],
  chosen: Record<string, string | null>,
  characterId: string,
  preset: VoicePreset,
): Record<string, VoicePreset | null> {
  const before = shownVoices(characters, chosen);
  const patch: Record<string, VoicePreset | null> = {
    [characterId]: autoVoiceOf(characters, chosen, characterId) === preset ? null : preset,
  };
  for (let round = 0; round <= characters.length; round++) {
    const after = shownVoices(characters, { ...chosen, ...patch });
    let moved = false;
    if (after[characterId] !== preset) {
      patch[characterId] = preset;
      moved = true;
    }
    for (const c of characters) {
      const was = before[c.id];
      if (c.id !== characterId && was && after[c.id] !== was) {
        patch[c.id] = was;
        moved = true;
      }
    }
    if (!moved) break;
  }
  return patch;
}

export function switchGender(
  characters: VoicedCharacter[],
  chosen: Record<string, string | null>,
  characterId: string,
): Record<string, VoicePreset | null> {
  const now = shownVoices(characters, chosen)[characterId];
  const target: VoiceGender = now && genderOfVoice(now) === 'm' ? 'f' : 'm';
  return voiceChoice(characters, chosen, characterId, recommendedVoice(characters, chosen, characterId, target));
}
