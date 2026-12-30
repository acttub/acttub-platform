import { act, renderHook } from '@testing-library/react-native';

import { useLoad } from '@/hooks/use-load';

test.each([null, undefined])('거절값이 %s여도 실패를 알리고 다시 시도하면 새 값을 보인다', async (reason) => {
  const read = jest.fn().mockRejectedValueOnce(reason).mockResolvedValueOnce('새 기록');
  const { result } = await renderHook(() => useLoad('기록', read));

  expect(result.current.data).toBeNull();
  expect(result.current.error).toBeTruthy();
  // 기록과 포트폴리오는 Error이면 그 문구를, 그 외에는 화면의 기본 문구를 쓴다.
  expect(result.current.error).not.toBeInstanceOf(Error);

  await act(async () => { await result.current.reload(); });
  expect(read.mock.calls).toEqual([['기록'], ['기록']]);
  expect(result.current.data).toBe('새 기록');
  expect(result.current.error).toBeNull();
});

test('정상 답 null은 오류가 아니며, 실제 오류를 받으면 그 값을 그대로 남긴다', async () => {
  const cause = new Error('연결이 끊겼어요');
  const read = jest.fn().mockResolvedValueOnce(null).mockRejectedValueOnce(cause);
  const { result } = await renderHook(() => useLoad('표지', read));
  expect(result.current.error).toBeNull();

  await act(async () => { await result.current.reload(); });
  expect(result.current.error).toBe(cause);
});
