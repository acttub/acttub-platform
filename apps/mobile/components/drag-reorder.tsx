import { useState, type ReactNode } from 'react';
import { StyleSheet, View } from 'react-native';
import { Gesture, GestureDetector } from 'react-native-gesture-handler';

import { shadowOverlay } from '@/constants/tokens';
import { useLatestRef } from '@/hooks/use-latest-ref';

const LONG_PRESS_MS = 300;

type Drag<T> = { id: string; translation: number; shift: number; order: readonly T[] };

/**
 * 길게 눌러 끌어 순서를 바꾸는 목록(포트폴리오 경력·사진). 끄는 동안 이웃 칸을 절반 넘게 지나면 자리를 바꾸고,
 * 놓을 때 순서가 바뀌었으면 `onReorder`에 새 순서를 넘긴다. 저장·실패 시 되돌림은 넘겨받는 쪽이 `items`로 한다.
 * 끄는 동안은 `onDragChange(true)`로 바깥 스크롤을 멈추게 한다.
 */
export function DragReorderList<T extends { id: string }>({
  items,
  axis,
  gap,
  disabled,
  renderItem,
  onReorder,
  onDragChange,
}: {
  items: readonly T[];
  axis: 'x' | 'y';
  gap: number;
  disabled?: boolean;
  renderItem: (item: T, index: number) => ReactNode;
  onReorder: (next: T[]) => void;
  onDragChange?: (dragging: boolean) => void;
}) {
  const [drag, setDrag] = useState<Drag<T> | null>(null);
  const dragRef = useLatestRef(drag);
  // 끄는 동안만 자리를 바꾼 순서를 보이고, 그 밖에는 저장 결과나 되돌려 받은 순서를 보인다.
  const shown = drag?.order ?? items;

  // 한 프레임에 이동과 놓기가 이어져도 놓는 순간의 순서를 읽는다.
  // 제스처가 쓰는 크기와 콜백은 한 번 만들고, 화면은 drag 상태만 그린다.
  const [session] = useState(() => ({
    sizes: new Map<string, number>(),
    read: () => dragRef.current,
    change(next: Drag<T> | null) {
      dragRef.current = next;
      setDrag(next);
    },
  }));

  const move = (id: string, translation: number) => {
    const current = session.read();
    if (!current || current.id !== id) return;
    const next = [...current.order];
    let shift = current.shift;
    let index = next.findIndex((item) => item.id === id);
    // 이웃 칸의 절반을 넘을 때마다 한 칸씩 바꾼다. 크기를 모르는 칸은 건너뛰지 않는다.
    const direction = translation > shift ? 1 : -1;
    while (next[index + direction]) {
      const neighbor = next[index + direction];
      const span = (session.sizes.get(neighbor.id) ?? 0) + gap;
      if (!(span > gap && direction * (translation - shift) > span / 2)) break;
      [next[index], next[index + direction]] = [neighbor, next[index]];
      shift += direction * span;
      index += direction;
    }
    session.change({ id, translation, shift, order: shift === current.shift ? current.order : next });
  };

  const drop = () => {
    const current = session.read();
    if (!current) return;
    session.change(null);
    onDragChange?.(false);
    if (current.order.some((item, i) => item.id !== items[i]?.id)) onReorder([...current.order]);
  };

  return (
    <View style={[axis === 'x' && styles.row, { gap }]}>
      {shown.map((item, index) => {
        const pan = Gesture.Pan()
          .activateAfterLongPress(LONG_PRESS_MS)
          .enabled(!disabled)
          .runOnJS(true)
          .withTestId(`drag-${item.id}`)
          .onStart(() => {
            onDragChange?.(true);
            session.change({ id: item.id, translation: 0, shift: 0, order: items });
          })
          .onUpdate((e) => move(item.id, axis === 'x' ? e.translationX : e.translationY))
          .onFinalize(drop);
        const lifted = drag?.id === item.id;
        const offset = lifted ? drag.translation - drag.shift : 0;
        return (
          <GestureDetector key={item.id} gesture={pan}>
            <View
              testID={`drag-item-${item.id}`}
              collapsable={false}
              onLayout={(e) => session.sizes.set(item.id, axis === 'x' ? e.nativeEvent.layout.width : e.nativeEvent.layout.height)}
              style={
                lifted
                  ? [styles.lifted, { transform: axis === 'x' ? [{ translateX: offset }, { scale: 1.03 }] : [{ translateY: offset }, { scale: 1.02 }] }]
                  : null
              }>
              {renderItem(item, index)}
            </View>
          </GestureDetector>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row' },
  lifted: { zIndex: 1, ...shadowOverlay },
});
