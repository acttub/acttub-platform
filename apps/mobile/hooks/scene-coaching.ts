import type { useRouter } from 'expo-router';

import { readLibraryVideo } from '@/hooks/use-library-video';
import { translate as t } from '@/lib/i18n';
import { savedFileFor } from '@/lib/library/library-runner';
import { setPickedVideo } from '@/lib/practice/picked-video';
import type { SceneTake } from '@/lib/practice/scene-takes';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { readingCoachScene } from '@/lib/reading/redesign-748';

type Router = ReturnType<typeof useRouter>;

/**
 * 찍은 장면 영상으로 새 연습 준비(app/upload)를 연다 — 대본 제목·내 배역을 장면 칸에 채운다. 「코칭 받음」은 시작한 뒤에 적는다.
 * 그 영상을 지웠으면 영상 없이 열어 다시 고르게 한다.
 */
export async function startSceneCoaching(
  router: Router,
  owner: string | null | undefined,
  script: { id: string; title: string; roles: readonly string[] },
  take: SceneTake | undefined,
  replace = false,
): Promise<void> {
  const pendingId = take?.pendingId;
  const video = owner && pendingId ? await readLibraryVideo(owner, pendingId).catch(() => null) : null;
  if (video && video.state !== 'missing') {
    const videoId = video.state === 'ready' ? video.videoId : null;
    setPickedVideo({
      videoId,
      pendingId: videoId ? null : (pendingId ?? null),
      uri: pendingId ? savedFileFor(pendingId) : null,
      playbackUrl: null,
      durationMs: take?.durationMs ?? null,
      source: 'record',
    });
  }
  setContinueOrigin({
    kind: 'reading',
    scene: readingCoachScene({ title: script.title, lineIds: [], scenes: [], startIndex: 0, myRoles: [...script.roles], t }),
    scriptId: script.id,
  });
  if (replace) router.replace('/upload');
  else router.push('/upload');
}
