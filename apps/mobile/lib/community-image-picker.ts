import * as ImagePicker from 'expo-image-picker';

import { discardDeviceFiles } from '@/lib/account-files';
import { api } from '@/lib/api';
import { PHOTO_MIME, uploadShrunkPhoto } from '@/lib/photo-upload';

export type PickResult = { kind: 'picked'; uris: string[] } | { kind: 'cancelled' | 'denied' | 'blocked' };

/**
 * 게시판 사진 고르기(SOMA-873). 고르기 전에 사진 접근 권한을 묻고, 다시 물을 수 없게 거절돼 있으면 'blocked' 를 돌려 화면이
 * 설정 열기 안내를 띄운다.
 */
export async function pickCommunityImages(limit: number): Promise<PickResult> {
  if (limit <= 0) return { kind: 'cancelled' };
  const permission = await ImagePicker.requestMediaLibraryPermissionsAsync();
  if (!permission.granted && permission.accessPrivileges !== 'limited') {
    return { kind: permission.canAskAgain === false ? 'blocked' : 'denied' };
  }
  const picked = await ImagePicker.launchImageLibraryAsync({
    mediaTypes: ['images'],
    allowsMultipleSelection: true,
    selectionLimit: limit,
    orderedSelection: true,
    quality: 1,
  });
  if (picked.canceled || picked.assets.length === 0) return { kind: 'cancelled' };
  return { kind: 'picked', uris: picked.assets.map((a) => a.uri) };
}

/** 고른 사진 한 장을 줄여 올리고 서버 사진 id 를 돌려준다. */
export function uploadPickedImage(uri: string): Promise<string> {
  return uploadShrunkPhoto(uri, {
    maxEdge: 1600,
    keepPicked: true,
    text: {
      unavailable: 'communityNew.imageUnavailable',
      unreadable: 'communityNew.imageUnreadable',
      failed: 'communityNew.imageFail',
    },
    createIntent: (size_bytes) => api.createCommunityImageIntent({ mime_type: PHOTO_MIME, size_bytes }),
    complete: async ({ image_id }) => {
      await api.completeCommunityImage(image_id);
      return image_id;
    },
  });
}

/** 화면을 닫을 때 고른 사진 복사본을 기기에서 지운다. 서버 주소(고치는 글의 기존 사진)는 건드리지 않는다. */
export function discardPickedImages(uris: string[]): void {
  const local = uris.filter((u) => u.startsWith('file:'));
  if (local.length) void discardDeviceFiles(local).catch(() => undefined);
}
