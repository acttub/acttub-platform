import { useCallback, useEffect, useEffectEvent, useRef, type ReactNode } from 'react';
import { Modal, Platform, Pressable, StyleSheet, Text, View } from 'react-native';

import { KeyboardLift } from '@/components/keyboard-lift';
import { Button } from '@/components/ui/buttons';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';

/**
 * 확인창 — 디자인 시스템 pen 「Dialog」. 폭 320, r-xl, 안쪽 24, 가운데 정렬, 제목 headline(결과 문장), 설명 body2 `text-sub`.
 * 버튼은 DialogButtons — 위 16 띄운 [취소 | 확인] 두 칸(Button 48). 위험한 확인은 danger.
 */
export function DialogCard({ title, message, children }: { title: string; message?: string | null; children?: ReactNode }) {
  return (
    <View style={styles.card}>
      <Text style={styles.title}>{title}</Text>
      {message ? <Text style={styles.message}>{message}</Text> : null}
      {children}
    </View>
  );
}

/**
 * 확인창 덮개 — 투명 Modal 위 scrim, 가운데에 DialogCard 를 놓는다. 키보드가 뜨면 남은 칸 가운데로 올라간다(KeyboardLift).
 * `onBackdropPress`가 있을 때만 바깥을 눌러 닫는다. 안드로이드 뒤로 가기는 `onRequestClose`가 받는다.
 * `onDismissed`는 확인창이 화면에서 완전히 사라진 뒤 불린다(useAfterDialog 가 쓴다).
 */
export function DialogModal({
  visible = true,
  onRequestClose,
  onBackdropPress,
  backdropTestID,
  onDismissed,
  children,
}: {
  visible?: boolean;
  onRequestClose: () => void;
  onDismissed?: () => void;
  onBackdropPress?: () => void;
  backdropTestID?: string;
  children: ReactNode;
}) {
  useAndroidDismissed(visible, onDismissed);
  return (
    <Modal transparent statusBarTranslucent visible={visible} animationType="fade" onRequestClose={onRequestClose} onDismiss={onDismissed}>
      <KeyboardLift>
        {/* 덮개와 카드 칸은 화면 읽기에서 한 덩어리가 되지 않게 접근 요소로 두지 않는다 — 안의 글·버튼을 하나씩 읽는다. */}
        <Pressable style={styles.backdrop} onPress={onBackdropPress} disabled={!onBackdropPress} testID={backdropTestID} accessible={false}>
          <Pressable style={styles.stop} onPress={(e) => e.stopPropagation()} accessible={false}>
            {children}
          </Pressable>
        </Pressable>
      </KeyboardLift>
    </Modal>
  );
}

/** RN Modal 의 onDismiss 는 iOS 에만 온다. 안드로이드는 visible 이 내려가면 창을 바로 떼므로 그 뒤에 알린다. */
export function useAndroidDismissed(visible: boolean, onDismissed?: () => void) {
  const shown = useRef(visible);
  const notifyDismissed = useEffectEvent(() => onDismissed?.());
  useEffect(() => {
    const closed = shown.current && !visible;
    shown.current = visible;
    if (closed && Platform.OS !== 'ios') notifyDismissed();
  }, [visible]);
}

/**
 * 확인창이나 메뉴를 닫고, 완전히 사라진 뒤에 할 일을 한 번 한다. 공유 시트·전면 광고처럼 OS 가 띄우는 창은 확인창 위에서 열지 않는다 — iOS 에서 그 창을
 * 닫을 때 확인창까지 화면에서 사라지는데 앱은 열린 줄 알아, 화면이 터치를 받지 않게 된다(SOMA-1270).
 * `onDismissed`는 DialogModal·AnchoredMenu 에 넘긴다.
 */
export function useAfterDialog(close: () => void): { closeThen: (next: () => void) => void; onDismissed: () => void } {
  const pending = useRef<(() => void) | null>(null);
  const closeThen = useCallback(
    (next: () => void) => {
      pending.current = next;
      close();
    },
    [close],
  );
  const onDismissed = useCallback(() => {
    const next = pending.current;
    pending.current = null;
    next?.();
  }, []);
  return { closeThen, onDismissed };
}

export function DialogButtons({
  cancelLabel,
  onCancel,
  confirmLabel,
  onConfirm,
  destructive,
  busy,
  confirmDisabled,
  busyLabel,
}: {
  /** 없으면 확인 하나만(알림창). */
  cancelLabel?: string;
  onCancel?: () => void;
  confirmLabel: string;
  onConfirm: () => void;
  destructive?: boolean;
  busy?: boolean;
  /** 바뀐 것이 없어 저장할 게 없을 때처럼 확인을 막는다. */
  confirmDisabled?: boolean;
  /** busy 동안 확인 버튼 문구(「저장하는 중…」). */
  busyLabel?: string;
}) {
  return (
    <View style={styles.buttonRow}>
      {cancelLabel ? (
        <Button variant="secondary" label={cancelLabel} onPress={() => onCancel?.()} disabled={busy} style={styles.fill} />
      ) : null}
      <Button
        variant={destructive ? 'danger' : 'primary'}
        label={confirmLabel}
        onPress={onConfirm}
        loading={busy}
        loadingLabel={busyLabel}
        disabled={confirmDisabled}
        style={styles.fill}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  card: { width: '100%', maxWidth: 320, backgroundColor: palette.bg, borderRadius: radius.xl, padding: space[6], gap: space[2] },
  title: { ...type.headline, color: palette.text, textAlign: 'center' },
  message: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  buttonRow: { flexDirection: 'row', gap: space[2], paddingTop: space[4] },
  fill: { flex: 1 },
  backdrop: { flex: 1, backgroundColor: palette.scrim, alignItems: 'center', justifyContent: 'center', padding: space.gutter },
  stop: { width: '100%', alignItems: 'center' },
});
