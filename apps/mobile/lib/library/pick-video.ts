import * as ImagePicker from 'expo-image-picker';

import { saveRecordingToLibrary } from '@/lib/library/library-runner';
import { videoRejectDialog } from '@/lib/library/video-checks';
import type { PickedVideo } from '@/lib/practice/picked-video';
import type { RecordedVideo } from '@/lib/recorded-video';
import { normalizeVideoDurationMs } from '@/lib/upload-input';
import { VIDEO_PICKER_OPTIONS } from '@/lib/video-picker-options';

/** 촬영 화면과 새 연습 준비가 같은 옵션으로 고르고 같은 밀리초 값으로 검사한다. */
export async function pickGalleryVideo(): Promise<RecordedVideo | null> {
  const result = await ImagePicker.launchImageLibraryAsync(VIDEO_PICKER_OPTIONS);
  if (result.canceled || !result.assets[0]) return null;
  const asset = result.assets[0];
  return {
    uri: asset.uri,
    durationMs: normalizeVideoDurationMs(asset.duration),
    name: asset.fileName ?? `video-${Date.now()}.mp4`,
    source: 'gallery',
  };
}

/** 보관함에 들어간 뒤에는 기기에 저장한 사본으로 미리 보고, 대기 항목으로 확정을 기다린다. */
export async function savePickedVideo(
  { uri, durationMs }: RecordedVideo,
  owner: string,
  faceMosaic: boolean,
  alert: (options: ReturnType<typeof videoRejectDialog>) => Promise<unknown> | void,
) {
  const result = await saveRecordingToLibrary({ uri, durationMs, owner, faceMosaic });
  if (result.kind === 'rejected') {
    await alert(videoRejectDialog(result.code));
    return null;
  }
  const { entry } = result;
  return { videoId: null, pendingId: entry.id, uri: entry.uri, playbackUrl: null, durationMs } satisfies PickedVideo;
}
