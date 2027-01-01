import * as FileSystem from 'expo-file-system/legacy';

import { discardDeviceFiles, trackTemporaryDeviceFile } from '@/lib/account-files';
import { api } from '@/lib/api';
import { errorCode } from '@/lib/api-request';
import { translate } from '@/lib/i18n';

export const PHOTO_MIME = 'image/jpeg';

/**
 * 사진 한 장을 올린다 — 프로필·포트폴리오·게시판 사진이 같이 쓴다. 영상 업로드와 같은 방식으로 서버가 저장소 주소를 주고
 * 앱이 거기에 직접 올린 뒤 끝났다고 알린다.
 *
 * 큰 사진을 거절하지 않고 항상 긴 변 `maxEdge` 의 JPEG 로 줄여서 올린다. 줄이는 네이티브 모듈(react-native-compressor)이 없는
 * 빌드(Expo Go 등)에서는 원본을 올리지 않고 막는다. 서버의 크기 제한과 이미지 검사는 앱을 거치지 않은 올리기를 막는 안전망이다.
 *
 * 고른 사진은 사진 고르기가 캐시에 만든 복사본이고 줄인 파일도 캐시에 생긴다. 얼굴이 담긴 사진이라 올리기가 끝나면(성공·실패
 * 모두) 지우고, 앱이 도중에 죽으면 다음 실행이 지우도록 장부에 적는다. 파일 정리의 실패는 올리기를 막지 않는다.
 */
export async function uploadShrunkPhoto<Intent extends { upload_url: string; upload_headers?: Record<string, string> }, Result>(
  picked: string,
  options: {
    maxEdge: number;
    /** 고른 복사본을 썸네일로 쓰는 화면이면 남긴다. 그 화면이 닫힐 때 지운다. */
    keepPicked?: boolean;
    text: {
      unavailable: 'profileName.photoUnavailable' | 'communityNew.imageUnavailable';
      unreadable: 'profileName.photoUnreadable' | 'communityNew.imageUnreadable';
      failed: 'profileName.photoFail' | 'communityNew.imageFail';
    };
    createIntent: (sizeBytes: number) => Promise<Intent>;
    complete: (intent: Intent) => Promise<Result>;
  },
): Promise<Result> {
  const { maxEdge, text } = options;
  const temporary = options.keepPicked ? [] : [picked];
  const track = (uri: string) => trackTemporaryDeviceFile(uri).catch(() => undefined);
  let compressor: typeof import('react-native-compressor');
  try {
    compressor = require('react-native-compressor');
  } catch {
    void discardDeviceFiles(temporary);
    throw new Error(translate(text.unavailable));
  }
  await track(picked);
  try {
    const uri = await compressor.Image.compress(picked, {
      compressionMethod: 'manual',
      maxWidth: maxEdge,
      maxHeight: maxEdge,
      output: 'jpg',
      quality: 0.85,
    });
    if (uri !== picked) {
      temporary.unshift(uri);
      await track(uri);
    }
    const file = await FileSystem.getInfoAsync(uri);
    if (!file.exists || !(file.size > 0)) throw new Error(translate(text.unreadable));
    const intent = await options.createIntent(file.size);
    const headers = { 'Content-Type': PHOTO_MIME, ...intent.upload_headers };
    const upload = await api.startUploadToUrl(intent.upload_url, uri, PHOTO_MIME, headers).result;
    if (upload.kind !== 'uploaded') throw new Error(translate(text.failed));
    // 앞의 사진이 밀려 확인을 시작하지 못했으면 올린 사진은 그대로다. 확인만 한 번 더 부른다.
    return await options.complete(intent).catch((error) => {
      if (errorCode(error) !== 'photo_check_busy') throw error;
      return options.complete(intent);
    });
  } finally {
    if (temporary.length) await discardDeviceFiles(temporary).catch(() => undefined);
  }
}
