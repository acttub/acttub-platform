import type { useAppDialog } from '@/components/app-dialog';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { forgetLocalCopy } from '@/lib/library/library-runner';
import { videoErrorMessage } from '@/lib/library/video-checks';
import { runTask } from '@/lib/run-task';

type Dialog = Pick<ReturnType<typeof useAppDialog>, 'confirm' | 'alert'>;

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
  const removed = await runTask(
    async () => {
      await (used ? api.purgeVideoFile(videoId) : api.deleteVideo(videoId));
    },
    (error) => void alert({ title: t('history.purgeFail'), message: videoErrorMessage(error) }),
  );
  if (removed) await forgetLocalCopy(videoId).catch(() => undefined);
  return removed;
}
