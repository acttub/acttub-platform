import { StatusBar } from 'expo-status-bar';
import { useState } from 'react';
import { Modal, Platform, type ModalProps } from 'react-native';

/**
 * 바탕이 아래 화면과 다른 전체 화면 Modal(SOMA-1413). iOS 의 Modal 은 열릴 때 아래 화면의 상태 줄 글자색을 붙잡고, 그 뒤에
 * `<StatusBar>` 값이 바뀌어야 따라간다. 창과 함께 올리면 붙잡기 전에 바뀌어 먹지 않으므로 다 열린 뒤(onShow) 정한다.
 * 화면 스택의 색은 iosStatusBar(lib/ios-status-bar)가 정한다.
 */
export function PageModal({ statusBar, visible, onShow, children, ...rest }: ModalProps & { statusBar: 'light' | 'dark' }) {
  const [shown, setShown] = useState(false);
  if (shown && !visible) setShown(false);
  return (
    <Modal
      {...rest}
      visible={visible}
      onShow={(event) => {
        setShown(true);
        return onShow?.(event);
      }}>
      {Platform.OS === 'ios' && shown && <StatusBar style={statusBar} animated />}
      {children}
    </Modal>
  );
}
