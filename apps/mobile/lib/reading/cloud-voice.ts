import { readSetting } from '../device-settings.ts';
import { deviceStorage } from '../device-storage.ts';

export type CloudVoiceConsent = 'granted' | 'denied' | 'undecided';

export type CloudVoiceStatus = {
  available: boolean;
  free_until: string | null;
  consent: CloudVoiceConsent;
  daily_limit: number;
  daily_used: number;
  /** 왜 쓸 수 있는가(SOMA-917). replay 는 무료 재연습에 이미 만든 목소리만 쓰는 회차(SOMA-1056). 못 쓰면 null. 옛 서버 응답에는 없다. */
  reason?: 'free_period' | 'pro' | 'first_reading' | 'replay' | null;
  /** 설정·한도는 괜찮은데 Pro 가 아니고 첫 리딩도 아니라서 못 쓰는 상태 — 「Pro는 계속 이 목소리로」 안내를 띄울 때다. */
  pro_only?: boolean;
  /** 들을 엔진의 목소리 목록(SOMA-1265). 옛 서버 응답에는 없다. */
  voices?: unknown;
  /** 서버가 지금 목소리를 만드는 모델. 받아 둔 음성의 열쇠에 넣어, 모델이 바뀌면 옛 음성을 틀지 않는다. 옛 서버 응답에는 없다. */
  voice_model?: string;
};

export const CLOUD_VOICE_KEY = 'acttub.cloudVoice';

/**
 * lines 는 이번 회차에 서버 음성으로 읽을 상대 대사 수. 남은 하루 한도가 그보다 적으면 회차 중간에 한도(429)에 걸려 남은 줄을
 * 기기 목소리로 읽게 되고, 같은 배역의 목소리가 중간에 바뀐다(SOMA-912). 그런 회차는 처음부터 앱 목소리로 읽는다.
 * 서버에 저장본이 있는 줄은 한도를 쓰지 않지만 기기는 알 수 없어 모두 센다.
 */
export function shouldUseCloudVoice(input: { enabled: boolean; status: CloudVoiceStatus | null; lines?: number }): boolean {
  const { enabled, status, lines = 0 } = input;
  return !!(
    enabled &&
    status?.available &&
    status.consent === 'granted' &&
    status.daily_used < status.daily_limit &&
    lines <= status.daily_limit - status.daily_used
  );
}

export type CloudVoiceError = { status?: number; code?: string } | null | undefined;

/** 이 회차에서는 더 받을 수 없다 — 한도를 다 썼거나 쓸 수 없는 회차다. 남은 줄을 서버에 묻지 않는다. */
export function shouldStopCloudVoiceForSession(error: CloudVoiceError): boolean {
  return error?.status === 429 || error?.code === 'cloud_voice_unavailable';
}

/**
 * 이 줄은 다시 묻지 않는다 — 서버가 거절했거나(400) 엔진이 이 줄을 못 만들었다. 못 만든 줄을 읽을 때 또 물으면 그만큼 조용히 기다리게
 * 된다. 다음 줄은 다시 묻는다.
 */
export function shouldSkipCloudVoiceForLine(error: CloudVoiceError): boolean {
  return error?.status === 400 || error?.code === 'cloud_voice_temporarily_unavailable';
}

export async function loadCloudVoiceEnabled(): Promise<boolean> {
  // 기본은 켜짐(10/25 사용자 결정) — 끈 적이 있을 때만 끈다. 켜져 있어도 동의·서버 한도가 따로 막는다(shouldUseCloudVoice).
  return (await readSetting(CLOUD_VOICE_KEY)) !== 'off';
}

export async function saveCloudVoiceEnabled(enabled: boolean): Promise<void> {
  // 쓰기 오류는 동의 창에서 알려야 하므로 그대로 전달한다.
  await deviceStorage().setItem(CLOUD_VOICE_KEY, enabled ? 'on' : 'off');
}

/** 동의 시트가 제목을 따로 보여 주므로 문서 첫 줄의 `# 제목` 은 떼고 본문만 그린다. */
export function consentBodyWithoutTitle(body: string): string {
  return body.replace(/^#\s[^\n]*\n+/, '');
}
