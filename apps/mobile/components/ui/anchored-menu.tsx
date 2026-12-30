import Feather from '@expo/vector-icons/Feather';
import { type ComponentProps, type ReactNode } from 'react';
import { Modal, Pressable, StyleSheet, Text, View, useWindowDimensions, type GestureResponderEvent } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useAndroidDismissed } from '@/components/ui/dialog';
import { palette } from '@/constants/palette';
import { radius, shadowOverlay, space, type } from '@/constants/tokens';

export type MenuAnchor = { x: number; y: number };

const MARGIN = 12;
const GAP = 8;

/** 누른 이벤트에서 화면 좌표(pageX/pageY)를 뽑는다. 좌표가 없으면 undefined(오른쪽 위에 뜬다). */
export function pt(e?: GestureResponderEvent): MenuAnchor | undefined {
  const n = e?.nativeEvent;
  if (!n || typeof n.pageX !== 'number' || typeof n.pageY !== 'number') return undefined;
  return { x: n.pageX, y: n.pageY };
}

/** 누른 점(anchor, 화면 좌표) 아래·위에 화면 밖으로 나가지 않게 메뉴 자리를 정한다. anchor 가 없으면 오른쪽 위. */
export function placeMenu(
  anchor: MenuAnchor | undefined,
  size: { width: number; height: number },
  screen: { width: number; height: number },
  insets: { top: number; bottom: number },
) {
  const width = Math.min(size.width, screen.width - MARGIN * 2);
  if (!anchor) return { left: screen.width - width - 16, top: insets.top + 56, width };
  const left = Math.min(Math.max(anchor.x - width / 2, MARGIN), screen.width - width - MARGIN);
  const maxBottom = screen.height - insets.bottom - MARGIN;
  let top = anchor.y + GAP;
  if (top + size.height > maxBottom) top = anchor.y - size.height - GAP;
  top = Math.min(Math.max(top, insets.top + MARGIN), Math.max(insets.top + MARGIN, maxBottom - size.height));
  return { left, top, width };
}

/** 메뉴 항목 높이와 카드 안쪽 위아래 — 메뉴 높이를 어림할 때 쓴다. */
export const MENU_ITEM_HEIGHT = 44;
export const MENU_PAD = space[1.5];

/**
 * ⋯ 동작 목록 — 디자인 시스템 pen 「Menu」. 누른 자리 바로 아래에 뜨고 덮개가 없다(투명 오버레이, 바깥을 누르면 닫힌다).
 * 폭 200, 1px `border`, r-md, 안쪽 위아래 6, shadow-overlay, clip 없음. 항목은 MenuItem 으로 그리고 삭제는 맨 아래에 둔다.
 * 높이는 항목 수로 어림해 자리를 잡는다(estimatedHeight).
 * 메뉴에서 OS 창이나 다른 모달을 열려면 `visible`을 내리고 `onDismissed`(완전히 사라진 뒤)에서 연다(useAfterDialog).
 */
export function AnchoredMenu({
  anchor,
  width = 200,
  estimatedHeight,
  onClose,
  visible = true,
  onDismissed,
  children,
}: {
  visible?: boolean;
  onDismissed?: () => void;
  anchor?: MenuAnchor;
  width?: number;
  estimatedHeight: number;
  onClose: () => void;
  children: ReactNode;
}) {
  useAndroidDismissed(visible, onDismissed);
  const screen = useWindowDimensions();
  const insets = useSafeAreaInsets();
  const pos = placeMenu(anchor, { width, height: estimatedHeight }, screen, insets);
  return (
    <Modal transparent statusBarTranslucent visible={visible} animationType="fade" onRequestClose={onClose} onDismiss={onDismissed}>
      {/* 덮개·카드가 접근성 요소가 되면 메뉴 항목이 하나로 묶여 따로 누를 수 없다. 닫기는 스크린리더 닫기 동작으로. */}
      <Pressable style={styles.overlay} onPress={onClose} accessible={false}>
        <Pressable
          testID="anchored-menu"
          accessible={false}
          style={[styles.card, { left: pos.left, top: pos.top, width: pos.width }]}
          onPress={(e) => e.stopPropagation()}>
          <View accessibilityViewIsModal onAccessibilityEscape={onClose}>
            {children}
          </View>
        </Pressable>
      </Pressable>
    </Modal>
  );
}

/** 메뉴 항목 한 줄 — 높이 44, 좌우 16, body2-bold. `destructive`는 danger 글자·아이콘, `selected`(고른 값)는 blue-deep 글자 + 오른쪽 체크. */
export function MenuItem({
  label,
  onPress,
  destructive,
  selected,
  icon,
  badge,
}: {
  label: string;
  onPress: () => void;
  destructive?: boolean;
  selected?: boolean;
  icon?: ComponentProps<typeof Feather>['name'];
  badge?: string;
}) {
  const color = destructive ? palette.danger : selected ? palette.blueDeep : palette.text;
  return (
    <Pressable
      style={({ pressed }) => [styles.item, pressed && styles.pressed]}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={selected === undefined ? undefined : { selected }}
      onPress={onPress}>
      {icon ? <Feather name={icon} size={18} color={color} /> : null}
      <Text style={[styles.label, { color }]} numberOfLines={1}>
        {label}
      </Text>
      {badge ? <Text style={styles.badge}>{badge}</Text> : null}
      {selected ? <Feather name="check" size={18} color={palette.blue} style={styles.check} /> : null}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  overlay: { flex: 1, backgroundColor: 'transparent' },
  card: {
    position: 'absolute',
    backgroundColor: palette.bg,
    borderWidth: 1,
    borderColor: palette.border,
    borderRadius: radius.md,
    paddingVertical: MENU_PAD,
    ...shadowOverlay,
  },
  item: { minHeight: MENU_ITEM_HEIGHT, flexDirection: 'row', alignItems: 'center', gap: space[1.5], paddingHorizontal: space[4] },
  pressed: { backgroundColor: palette.bgSoft },
  label: { ...type.body2Bold, flexShrink: 1 },
  check: { marginLeft: 'auto' },
  badge: { ...type.micro, color: palette.blueDeep, backgroundColor: palette.blueSoft, borderRadius: radius.full, overflow: 'hidden', paddingHorizontal: space[2], paddingVertical: 2 },
});
