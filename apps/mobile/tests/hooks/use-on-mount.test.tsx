import { renderHook } from '@testing-library/react-native';

import { useOnMount } from '@/hooks/use-on-mount';

test('다시 그려도 처음 열 때만 실행하고 떠날 때 그때의 작업을 한 번 정리한다', async () => {
  const events: string[] = [];
  const view = await renderHook((id: string) => useOnMount(() => {
    events.push(`열기 ${id}`);
    return () => {
      events.push(`닫기 ${id}`);
    };
  }), { initialProps: 'a' });

  await view.rerender('b');
  expect(events).toEqual(['열기 a']);
  await view.unmount();
  expect(events).toEqual(['열기 a', '닫기 a']);
});
