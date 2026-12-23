import { StatusBar } from 'expo-status-bar';
import { Platform } from 'react-native';

/**
 * 전체 화면 Modal 안에 두는 iOS 상태 줄 글자색(SOMA-1413). iOS 의 Modal 은 열릴 때 아래 화면의 글자색을 붙잡고, 안에서 `<StatusBar>`로
 * 다른 값을 정해야 바뀐다. 바탕이 아래 화면과 다른 창에 둔다. 화면 스택의 색은 iosStatusBar(lib/ios-status-bar)가 정한다.
 */
export function ModalStatusBar({ style }: { style: 'light' | 'dark' }) {
  return Platform.OS === 'ios' ? <StatusBar style={style} /> : null;
}
