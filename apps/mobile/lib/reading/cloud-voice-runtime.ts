import { File, Paths } from 'expo-file-system';

import { api } from '@/lib/api';
import { downloadFile } from '@/lib/reading/download-file';
import type { SpeechLine } from '@/lib/reading/tts/prefetch';
import { speechScriptFileName } from '@/lib/reading/tts/speech-file';
import { speechKey } from '@/lib/reading/tts/speech-key';

/**
 * 회차의 줄 하나를 서버 음성으로 받는다. 글과 목소리는 서버가 제 대본에서 읽고, 여기서는 받아 둔 음성의 열쇠만 가른다.
 *
 * @param from.model 서버가 지금 쓰는 모델(상태 응답의 `voice_model`). 이 칸이 없는 서버면 예전 열쇠 그대로다.
 */
export async function synthesizeCloudSpeech(line: SpeechLine, from: { scriptId: string; sessionId: string; model?: string }): Promise<string> {
  const { text, lang, preset, lineId, part } = line;
  const key = speechKey({ text, locale: lang, preset, variant: from.model ?? 'remote', steps: 0, speed: 1, source: 'cloud' });
  const out = new File(Paths.cache, speechScriptFileName(from.scriptId, key));
  if (out.exists) return out.uri;
  const result = await api.synthesizeCloudVoice({ sessionId: from.sessionId, lineId, part });
  return downloadFile(result.audio_url, out);
}
