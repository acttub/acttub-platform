import type { DialogAction, useAppDialog } from '@/components/app-dialog';
import type { MenuAnchor } from '@/components/ui/anchored-menu';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { practiceGroupActions } from '@/lib/practice/group-actions';
import { groupTitle } from '@/lib/practice/groups';
import type { PracticeGroup, PracticeGroupDetail } from '@/lib/practice/types';

type Groups = PracticeGroupDetail[] | null;
type ListMenu = {
  open: () => void;
  favorite?: boolean;
  setGroups: (change: (groups: Groups) => Groups) => void;
  reload: () => void;
};
type DetailMenu = {
  rename: () => void;
  videoActions: DialogAction[];
  onHidden: (hidden: PracticeGroupDetail) => void;
  onDeleted: () => void;
};

/** 목록은 삭제를 확인하면 먼저 빼고 실패하면 다시 읽는다. 상세는 성공한 뒤 이동한다. */
export function practiceGroupMenu(
  dialog: Pick<ReturnType<typeof useAppDialog>, 'sheet' | 'alert' | 'confirm'>,
  group: PracticeGroup,
  anchor: MenuAnchor | undefined,
  menu: ListMenu | DetailMenu,
) {
  const actions = practiceGroupActions(dialog);
  const detail = 'rename' in menu;
  const replace = (next: PracticeGroupDetail) => {
    if (detail) menu.onHidden(next);
    else menu.setGroups((prev) => prev && prev.map((g) => (g.root_id === next.root_id ? next : g)));
  };
  const hide = async () => {
    const hidden = await actions.hide(group);
    if (hidden) replace(hidden);
  };
  const remove = async () => {
    if (detail) {
      if (await actions.remove(group)) menu.onDeleted();
    } else {
      await actions.remove(group, {
        onConfirmed: () => menu.setGroups((prev) => prev && prev.filter((g) => g.root_id !== group.root_id)),
        onFailed: menu.reload,
      });
    }
  };

  const items: DialogAction[] = [];
  if (detail) {
    items.push({ label: t('history.menuRename'), icon: 'edit-2', afterClose: true, onPress: menu.rename });
  } else {
    items.push({ label: t('history.fullView'), onPress: menu.open });
    if (menu.favorite) {
      items.push({
        label: t(group.favorite ? 'history.favOff' : 'history.favOn'),
        onPress: () => void api.patchPracticeGroup(group.root_id, { favorite: !group.favorite }).then(replace, menu.reload),
      });
    }
  }
  items.push({ label: t('history.menuHide'), icon: detail ? 'eye-off' : undefined, onPress: hide });
  if (detail) items.push(...menu.videoActions);
  items.push({ label: t('history.menuDelete'), icon: detail ? 'trash-2' : undefined, destructive: true, onPress: remove });
  void dialog.sheet({ anchor, title: detail ? t('history.menuTitle') : groupTitle(group), actions: items });
}
