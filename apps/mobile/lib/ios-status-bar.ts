import { Platform } from 'react-native';

/**
 * iOS 상태 줄 글자색을 정하는 화면 스택 옵션(SOMA-1413). iOS 는 화면 스택 안에서 `<StatusBar style>`을 쓰지 않고 맨 위 화면의
 * statusBarStyle 을 쓴다. 안 정하면 기본값 auto 가 기기 다크 모드를 따라, 밝은 화면 위에 흰 글자가 나온다.
 * 안드로이드는 `<StatusBar>`가 정하므로 비워 둔다. 그래서 색이 다른 화면은 둘을 같은 값으로 함께 둔다.
 */
export function iosStatusBar(style: 'light' | 'dark'): { statusBarStyle?: 'light' | 'dark' } {
  return Platform.OS === 'ios' ? { statusBarStyle: style } : {};
}
