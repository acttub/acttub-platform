import * as ImagePicker from 'expo-image-picker';

import { api, type MeResponse } from '@/lib/api';
import { PHOTO_MIME, uploadShrunkPhoto } from '@/lib/photo-upload';
import type { Portfolio } from '@/lib/portfolio';

const PROFILE_PHOTO = {
  maxEdge: 2048,
  text: {
    unavailable: 'profileName.photoUnavailable',
    unreadable: 'profileName.photoUnreadable',
    failed: 'profileName.photoFail',
  },
} as const;

/** 갤러리에서 사진 한 장을 고른다. 취소하면 null. `onPicked` 는 올리기 직전에 불러 화면이 이때부터 「올리는 중」을 보인다. */
async function pickPhoto(crop: { allowsEditing: boolean; aspect?: [number, number] }, onPicked?: () => void): Promise<string | null> {
  const picked = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], ...crop, quality: 1 });
  if (picked.canceled || !picked.assets[0]) return null;
  onPicked?.();
  return picked.assets[0].uri;
}

/** 프로필 사진 — 고를 때 정사각으로 잘라 올린다. 서버가 옛 사진을 바꾼다. */
export async function pickAndUploadProfilePhoto(onPicked?: () => void): Promise<MeResponse | null> {
  const uri = await pickPhoto({ allowsEditing: true, aspect: [1, 1] }, onPicked);
  if (!uri) return null;
  return uploadShrunkPhoto(uri, {
    ...PROFILE_PHOTO,
    createIntent: (size_bytes) => api.createProfilePhotoIntent({ content_type: PHOTO_MIME, size_bytes }),
    complete: () => api.completeProfilePhoto(),
  });
}

/** 포트폴리오 사진 — 비율을 그대로 두고 목록 맨 끝에 붙는다. 바뀐 포트폴리오 전체를 돌려준다. */
export async function pickAndUploadPortfolioPhoto(onPicked?: () => void): Promise<Portfolio | null> {
  const uri = await pickPhoto({ allowsEditing: false }, onPicked);
  if (!uri) return null;
  return uploadShrunkPhoto(uri, {
    ...PROFILE_PHOTO,
    createIntent: (size_bytes) => api.createPortfolioPhotoIntent({ content_type: PHOTO_MIME, size_bytes }),
    complete: ({ photo_id }) => api.completePortfolioPhoto(photo_id),
  });
}

/** 프로필 사진을 지우고 바뀐 내 계정을 돌려준다. 사진이 없어도 된다(멱등). */
export async function removeProfilePhoto(): Promise<MeResponse> {
  await api.deleteProfilePhoto();
  return api.me();
}
