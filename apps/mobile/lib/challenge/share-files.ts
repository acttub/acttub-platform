import { Directory, File, Paths } from 'expo-file-system';

import { trackTemporaryDeviceFile } from '@/lib/account-files';

import type { VideoDeps } from './share.ts';

const SHARE_FILE_PREFIX = 'acttub-share-';

/**
 * 지난번 공유 때 받아 둔 영상을 지운다. 인스타 스토리는 앱을 열자마자(안드로이드) 끝났다고 알려 오고 그 뒤에 파일을
 * 읽으므로, 보낸 직후에는 지우지 않고 다음 공유를 시작할 때 정리한다.
 */
function removeOldShareFiles(): void {
  try {
    for (const item of new Directory(Paths.cache).list()) {
      if (item instanceof File && item.name.startsWith(SHARE_FILE_PREFIX)) item.delete();
    }
  } catch {
    // 못 지워도 OS 가 캐시를 비운다.
  }
}

/** 재생 주소의 영상을 임시 폴더로 받는다. */
export const videoDeps: VideoDeps = {
  download: async (url) => {
    removeOldShareFiles();
    const target = new File(Paths.cache, `${SHARE_FILE_PREFIX}${Date.now()}.mp4`);
    const file = await File.downloadFileAsync(url, target);
    await trackTemporaryDeviceFile(file.uri);
    return { uri: file.uri, size: typeof file.size === 'number' ? file.size : null };
  },
  remove: (uri) => {
    try {
      new File(uri).delete();
    } catch {
      // 임시 파일이라 못 지워도 OS 가 캐시를 비운다.
    }
  },
};
