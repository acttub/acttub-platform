/**
 * 이 기기에서 비울 메모리와 저장 키(account.withdraw · account.logout).
 *
 * 탈퇴는 서버에서 이메일·이름·로그인 연결을 파기하는데, 기기에도 같은 것들이 남아 있다 —
 * 이름과 지난번에 통과한 내 정보는 SecureStore, 동의 기록·본 적 있음 표시·중단된 분석·대본은 AsyncStorage, 그리고 파일
 * (리딩 녹음, 대본을 읽어 준 음성 합성 결과, 올리려고 줄인 사진·영상, 고르거나 찍은 영상의 복사본, 그림 임시 저장소).
 * 서버만 지우고 여기를 두면 다음에 켰을 때 떠난 사람의 이름이 그대로 뜨고, 얼굴과 목소리가
 * 기기에 남는다.
 *
 * 로그아웃과 탈퇴에서 파일을 지우는 시점은 local-account-data.ts 가 정한다.
 */
import AsyncStorage from '@react-native-async-storage/async-storage';

import { forgetPassedGate } from './passed-gate.ts';
import { deleteUserName } from './profile.ts';
import { resetCommunityPostSeeds } from './community-post-seed.ts';
import { HOME_SNAPSHOT_PREFIX } from './home-snapshot.ts';
import { resetPracticeState } from './practice/session-state.ts';
import { clearPickedVideo } from './practice/picked-video.ts';
import { resetReadingState } from './reading/store.ts';
import { resetLastReads } from './last-reads.ts';
import { resetMessageBoxes } from './message-box.ts';
import { takeRecordedVideo } from './recorded-video.ts';
import { resetSkeletonHints, SKELETON_HINT_KEY } from './skeleton-hint.ts';

/**
 * 키를 하나씩 나열하지 않고 `acttub.` 접두사로 쓸어내는 이유: 저장소를 새로 하나
 * 늘릴 때마다 이 목록에 추가하는 걸 잊으면 조용히 남는다. 지워서 문제가 되는 것은
 * 이 접두사 아래에 두지 않는다.
 */
const KEY_PREFIX = 'acttub.';

/** 메모리에만 있는 계정 자료. 계정 자료를 모듈 변수에 새로 두면 비우는 함수를 여기에 더한다. */
export function resetAccountMemory(): void {
  resetPracticeState();
  clearPickedVideo();
  takeRecordedVideo();
  resetReadingState();
  resetMessageBoxes();
  resetSkeletonHints();
  resetLastReads();
  resetCommunityPostSeeds();
}

/**
 * 로그아웃 때 지우는 계정 캐시 — 이름과 내 정보, 지난번 홈, 옛 빌드가 기기에 두던 동의 상태·프로필 사진·소개.
 * 나머지(중단된 분석, 본 적 있음 표시, 대본, 파일)는 남긴다. 배우의 자료는 모두 서버에 있어
 * 기기에서 잃는 것이 없고, 기기 자료를 전부 지우는 것은 탈퇴(clearLocalAccountData)다.
 */
const ACCOUNT_CACHE_KEYS = [
  'acttub.consentPrefs',
  'acttub.profilePhotoUri',
  'acttub.profileBio',
  'acttub.push.settings',
  SKELETON_HINT_KEY,
];

/** 이름과 내 정보는 SecureStore에, 토큰은 token-store에서 따로 지운다. */
const deleteSecured = () => Promise.allSettled([deleteUserName(), forgetPassedGate()]);

export function clearAccountKeys(scope: 'cache' | 'all') {
  if (scope === 'all') return Promise.allSettled([clearPrefixedKeys(KEY_PREFIX), deleteSecured()]);
  return Promise.allSettled([
    AsyncStorage.multiRemove(ACCOUNT_CACHE_KEYS),
    clearPrefixedKeys(HOME_SNAPSHOT_PREFIX),
    deleteSecured(),
  ]);
}

async function clearPrefixedKeys(prefix: string): Promise<void> {
  const keys = await AsyncStorage.getAllKeys();
  const mine = keys.filter((key) => key.startsWith(prefix));
  if (mine.length > 0) await AsyncStorage.multiRemove(mine);
}
