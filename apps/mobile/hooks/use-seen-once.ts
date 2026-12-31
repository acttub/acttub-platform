import { useIsFocused } from 'expo-router/react-navigation';
import { useState } from 'react';

/**
 * 이 화면이 한 번이라도 보였는가. 탭 화면은 홈이 뜬 뒤 보이지 않게 미리 만들어지므로(lib/tab-warmup), 첫 화면을 그리는 데
 * 필요 없는 요청은 이 값이 참이 된 뒤에 보낸다. 한 번 참이 되면 가려져도 그대로다.
 */
export function useSeenOnce(): boolean {
  const focused = useIsFocused();
  const [seen, setSeen] = useState(focused);
  if (focused && !seen) setSeen(true);
  return seen || focused;
}
