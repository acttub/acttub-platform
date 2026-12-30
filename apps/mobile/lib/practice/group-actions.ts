import type { useAppDialog } from '@/components/app-dialog';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { forgetLocalCopy } from '@/lib/library/library-runner';
import type { PracticeGroup, PracticeGroupDetail } from '@/lib/practice/types';
import { runTask } from '@/lib/run-task';

type Dialog = Pick<ReturnType<typeof useAppDialog>, 'confirm' | 'alert'>;

/** 연습 묶음 숨기기와 지우기 — 확인을 묻고, 실패하면 알린다. 기록·프로필·묶음 화면이 같이 쓴다. */
export function practiceGroupActions({ confirm, alert }: Dialog) {
  const failed = (title: string, error: unknown) =>
    void alert({ title: t(title), message: error instanceof Error ? error.message : t('history.deleteFail') });
  return {
    /** 숨김은 묶음 전체이고 되돌릴 수 있다. 노트·대화·영상은 그대로다. 숨긴 묶음을 주고, 그만뒀거나 실패하면 null. */
    async hide(group: PracticeGroup): Promise<PracticeGroupDetail | null> {
      const ok = await confirm({ title: t('history.hideTitle'), message: t('history.hideNotice'), confirmLabel: t('history.hideConfirm') });
      return ok ? this.setHidden(group, true) : null;
    },
    async setHidden(group: PracticeGroup, hidden: boolean): Promise<PracticeGroupDetail | null> {
      try {
        return await api.patchPracticeGroup(group.root_id, { hidden });
      } catch (e) {
        failed('history.deleteFailTitle', e);
        return null;
      }
    },
    /** 영구 삭제. 폰에 남은 그 묶음의 영상도 지운다. onConfirmed 는 서버 답을 기다리기 전에 부른다. 지웠으면 true. */
    async remove(group: PracticeGroup, { onConfirmed, onFailed }: { onConfirmed?: () => void; onFailed?: () => void } = {}): Promise<boolean> {
      const ok = await confirm({
        title: t('history.deleteConfirmTitle'),
        message: t('history.deleteConfirmBody'),
        confirmLabel: t('history.deleteConfirm'),
        destructive: true,
      });
      if (!ok) return false;
      onConfirmed?.();
      const removed = await runTask(
        () => api.deletePracticeGroup(group.root_id),
        (error) => {
          onFailed?.();
          failed('history.deleteGroupFailTitle', error);
        },
      );
      if (!removed) return false;
      for (const { video_id } of group.practices) if (video_id) await forgetLocalCopy(video_id);
      return true;
    },
  };
}
