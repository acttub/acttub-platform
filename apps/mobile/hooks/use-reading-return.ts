import { useEffect, useEffectEvent } from 'react';
import { AppState } from 'react-native';

/** 권한 안내를 보는 동안 설정 앱에서 돌아오면 권한을 다시 읽는다. OS 권한 창은 띄우지 않는다. */
export function useReadingReturn<T>(waiting: boolean, check: () => Promise<T>, apply: (value: T) => void) {
  const checked = useEffectEvent(apply);
  useEffect(() => {
    if (!waiting) return;
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') void check().then((value) => checked(value));
    });
    return () => sub.remove();
  }, [waiting, check]);
}
