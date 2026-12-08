import { File, Paths } from 'expo-file-system';

import { api } from '@/lib/api';
import { currentLanguage } from '@/lib/i18n';
import type { CloudVoicePreset } from '@/lib/reading/cloud-voice';
import { speechScriptFileName } from '@/lib/reading/tts/speech-file';
import { speechKey } from '@/lib/reading/tts/speech-key';

/** 상대역 말투를 붙여 달라고 할 줄(SOMA-1231). 줄 id 를 모르면 말투 없이 예전처럼 요청한다. */
export type CloudSpeechLine = { lineId: string; tone: string };

/** lang 은 그 줄의 말(SOMA-751) — 서버 목소리는 글의 말을 스스로 알아듣고, 여기서는 저장본 열쇠만 가른다. */
export async function synthesizeCloudSpeech(
  text: string,
  scriptId: string,
  preset: string,
  lang?: string,
  sessionId?: string,
  line?: CloudSpeechLine,
): Promise<string> {
  const clean = text.trim();
  // 말투가 있으면 열쇠를 가른다. 없으면 예전 열쇠 그대로라 받아 둔 파일을 다시 쓴다.
  const variant = line ? `remote tone:${line.tone}` : 'remote';
  const key = speechKey({ text: clean, locale: lang || currentLanguage(), preset, variant, steps: 0, speed: 1, source: 'cloud' });
  const out = new File(Paths.cache, speechScriptFileName(scriptId, key));
  if (out.exists) return out.uri;
  const result = await api.synthesizeCloudVoice(clean, preset as CloudVoicePreset, sessionId, line?.lineId);
  await File.downloadFileAsync(result.audio_url, out);
  return out.uri;
}
