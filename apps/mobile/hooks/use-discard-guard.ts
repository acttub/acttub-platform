import { useNavigation, usePreventRemove } from 'expo-router/react-navigation';
import { useEffect, useRef } from 'react';

/**
 * 쓰던 내용이 있는 화면에서 나갈 때 버릴지 묻는다. 머리 뒤로 버튼(`router.back()`), 안드로이드 뒤로 키, iOS 밀어서 나가기를 한 규칙으로 막는다.
 * iOS 밀기는 `usePreventRemove`로 막히지 않아(SOMA-966) 쓰던 내용이 있는 동안 끈다. 화면이 따로 챙기지 않게 여기서 한다.
 *
 * `ask`는 버리기로 하면 true 를 준다. 저장이 끝나 스스로 나갈 때는 돌려받은 함수를 먼저 불러 묻지 않고 보낸다.
 */
export function useDiscardGuard(dirty: boolean, ask: () => Promise<boolean>): () => void {
  const navigation = useNavigation();
  const released = useRef(false);
  usePreventRemove(dirty, ({ repeat }) => {
    if (released.current) {
      repeat();
      return;
    }
    void ask().then((discard) => {
      if (discard) repeat();
    });
  });
  useEffect(() => {
    navigation.setOptions({ gestureEnabled: !dirty });
  }, [navigation, dirty]);
  return () => {
    released.current = true;
  };
}
