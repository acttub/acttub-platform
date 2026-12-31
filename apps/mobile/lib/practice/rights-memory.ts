import AsyncStorage from '@react-native-async-storage/async-storage';

import { readSetting, saveSetting, type SettingsStore } from '../device-settings.ts';

/**
 * 새 연습 권리 체크를 기억한다(SOMA-984). 한 번 동의하고 코칭을 시작했으면 이 기기·이 계정에서는 다음부터 체크된 채로 연다.
 * 체크 줄은 그대로 보이므로 배우가 언제든 끌 수 있다. 못 읽으면 체크하지 않은 것으로 둔다(동의를 지어내지 않는다).
 */
export const RIGHTS_AGREED_KEY = 'acttub.practice.rightsAgreed';

function keyFor(userId: string): string {
  return `${RIGHTS_AGREED_KEY}:${userId}`;
}

export async function hasAgreedRights(userId: string | null | undefined, storage: SettingsStore = AsyncStorage): Promise<boolean> {
  return !!userId && (await readSetting(keyFor(userId), storage)) === '1';
}

export async function rememberAgreedRights(userId: string | null | undefined, storage: SettingsStore = AsyncStorage): Promise<void> {
  if (userId) await saveSetting(keyFor(userId), '1', storage);
}
