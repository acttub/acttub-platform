import { api } from '@/lib/api';
import { loadCloudVoiceEnabled, shouldUseCloudVoice } from '@/lib/reading/cloud-voice';
import type { VoiceEngine } from '@/lib/reading/voice-set';

/** 이 대본을 지금 읽으면 쓸 목소리 — 서버의 고품질 목소리인가 기기 목소리인가. 서버에 묻지 못하면 기기로 본다. */
export async function voiceEngineFor(scriptId: string | undefined): Promise<VoiceEngine> {
  const [enabled, status] = await Promise.all([
    loadCloudVoiceEnabled(),
    api.getCloudVoiceStatus(scriptId ? { scriptId } : undefined).catch(() => null),
  ]);
  return shouldUseCloudVoice({ enabled, status }) ? 'cloud' : 'device';
}
