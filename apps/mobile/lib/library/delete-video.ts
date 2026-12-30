import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { forgetLocalCopy } from '@/lib/library/library-runner';
import { videoErrorMessage } from '@/lib/library/video-checks';

type Dialog = {
  confirm: (options: { title: string; message: string; confirmLabel: string; destructive?: boolean }) => Promise<boolean>;
  alert: (options: { title: string; message: string }) => Promise<unknown>;
};

/**
 * 영상 지우기 — 확인을 묻고, 서버와 폰에서 지우고, 실패하면 까닭을 알린다. 지웠으면 true.
 * 연습이나 챌린지에 쓴 영상(`used`)은 기록을 남기고 영상 파일만 지운다(practice.library 「파일만 파기」).
 */
export async function deleteVideo({ confirm, alert }: Dialog, videoId: string, used: boolean): Promise<boolean> {
  const ok = await confirm({
    title: t('history.purgeTitle'),
    message: t('history.purgeBody'),
    confirmLabel: t('history.purgeConfirm'),
    destructive: true,
  });
  if (!ok) return false;
  try {
    await (used ? api.purgeVideoFile(videoId) : api.deleteVideo(videoId));
  } catch (e) {
    void alert({ title: t('history.purgeFail'), message: videoErrorMessage(e) });
    return false;
  }
  await forgetLocalCopy(videoId).catch(() => undefined);
  return true;
}
