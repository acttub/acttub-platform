/**
 * 지난번에 동의와 프로필 확인을 통과한 사람 — 앱을 켤 때 서버의 확인을 기다리지 않고 홈부터 그린다.
 *
 * 확인은 그대로 뒤에서 하고, 결과가 다르면 그때 재동의 팝업이나 로그인 화면으로 간다. 권한은 서버가 요청마다 보므로
 * 여기 남긴 것으로 열리는 것은 없다. 이메일과 생년월일이 들어 있어 토큰처럼 SecureStore 에 둔다. 로그아웃하면 지운다(local-account-data).
 */
import * as SecureStore from 'expo-secure-store';

import type { MeResponse } from './api.ts';

const KEY = 'acttub.passedGate';
const MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

export async function readPassedGate(now = Date.now()): Promise<MeResponse | null> {
  try {
    const text = await SecureStore.getItemAsync(KEY);
    const kept = text ? (JSON.parse(text) as { at?: number; me?: MeResponse }) : null;
    return kept?.me?.profile_complete && now - (kept.at ?? 0) < MAX_AGE_MS ? kept.me : null;
  } catch {
    return null;
  }
}

export async function rememberPassedGate(me: MeResponse, now = Date.now()): Promise<void> {
  await SecureStore.setItemAsync(KEY, JSON.stringify({ at: now, me }));
}

export async function forgetPassedGate(): Promise<void> {
  await SecureStore.deleteItemAsync(KEY);
}
