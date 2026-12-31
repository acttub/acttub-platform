import type { GestureResponderEvent } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { pt } from '@/components/ui/anchored-menu';
import { translate as t } from '@/lib/i18n';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import { deleteScript, deleteSession } from '@/lib/reading/store';
import { runTask } from '@/lib/run-task';

/** 목록은 삭제를 시도한 뒤 다시 받고, 상세는 성공했을 때만 목록으로 돌아간다. */
export function useScriptMenu<T extends { id: string; title: string }>(options: {
  edit: (script: T) => void;
  changeVoices?: () => void;
  onDeleted?: () => void;
  onSettled?: () => void;
}) {
  const { confirm, sheet, alert, dialog } = useAppDialog();
  const remove = async (kind: 'script' | 'session', id: string, onDeleted?: () => void, onSettled?: () => void) => {
    const session = kind === 'session';
    const ok = await confirm({
      title: t(session ? 'reading.deleteSessionTitle' : 'reading.deleteTitle'),
      message: t(session ? 'reading.deleteSessionBody' : 'reading.deleteBody'),
      confirmLabel: t('common.delete'),
      destructive: true,
    });
    if (!ok) return;
    await runTask(
      async () => {
        await (session ? deleteSession(id) : deleteScript(id));
        onDeleted?.();
      },
      (e) => void alert({ title: t('reading.deleteFailTitle'), message: scriptErrorMessage(e) }),
      onSettled,
    );
  };
  const more = (script: T, e?: GestureResponderEvent) => void sheet({
    anchor: pt(e),
    title: script.title,
    actions: [
      { label: t('reading.editAction'), icon: 'edit-2', onPress: () => options.edit(script) },
      ...(options.changeVoices ? [{ label: t('reading.changeVoices'), icon: 'volume-2' as const, onPress: options.changeVoices }] : []),
      {
        label: t('reading.deleteAction'),
        icon: 'trash-2',
        destructive: true,
        onPress: () => void remove('script', script.id, options.onDeleted, options.onSettled),
      },
    ],
  });
  const removeSession = (id: string, reload: () => void) => remove('session', id, reload);
  return { more, removeSession, alert, dialog };
}
