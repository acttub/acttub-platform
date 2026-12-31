import AsyncStorage from '@react-native-async-storage/async-storage';
import { Image } from 'expo-image';

import { deleteDeviceFile, listAccountCacheFiles, purgeDeviceFiles, purgeLibraryFiles } from '@/lib/account-files';
import { clearAccountKeys, resetAccountMemory } from '@/lib/local-account-wipe';
import { READING_SCRIPTS_KEY, recordingFileUris } from '@/lib/reading/store';

/** 로그아웃 — 계정 캐시(이름, 동의 상태)만 지운다. */
export async function clearAccountCache(): Promise<void> {
  resetAccountMemory();
  await clearAccountKeys('cache');
}

/** 그림 임시 저장소(영상 첫 장면, 프로필 사진)를 비운다. */
const clearImageCache = async () => Promise.allSettled([Image.clearMemoryCache(), Image.clearDiskCache()]);

/** 탈퇴 — 이 기기에 저장된 계정 자료(캐시, 파일, 메모리 상태)를 전부 지운다. */
export async function clearLocalAccountData(): Promise<void> {
  // 메모리에만 있는 것부터. 실패할 수 없고, 아래가 느려도 화면이 먼저 비워진다.
  resetAccountMemory();
  // 파일이 키보다 먼저다 — 녹음 파일의 위치는 대본 저장소에만 적혀 있다.
  const files = [
    ...recordingFileUris(await AsyncStorage.getItem(READING_SCRIPTS_KEY).catch(() => null)),
    ...(await listAccountCacheFiles().catch(() => [])),
  ];
  // 하나가 실패해도 나머지는 지운다. 절반이라도 지우는 게 전부 남기는 것보다 낫다.
  await Promise.allSettled([
    purgeDeviceFiles(),
    clearImageCache(),
    purgeLibraryFiles(),
    ...files.map((uri) => deleteDeviceFile(uri)),
  ]);
  await clearAccountKeys('all');
}
