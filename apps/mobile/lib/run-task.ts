/**
 * 화면 안의 `try … catch … finally` 를 대신한다. React Compiler 는 `finally` 나 `try` 안의 조건식을 만나면 그 화면 전체를
 * 건너뛰므로(tests/react-compiler-skips.test.mjs), 그 문법은 화면 밖인 여기에만 둔다.
 *
 * `run` 이 끝까지 갔거나 스스로 `return` 하면 true, 던져서 `onError` 로 갔으면 false 로 풀린다. `done` 은 어느 쪽이든 마지막에 돈다.
 */
export async function runTask(
  run: () => Promise<void>,
  onError: (error: unknown) => void | Promise<void>,
  done?: () => void,
): Promise<boolean> {
  try {
    await run();
    return true;
  } catch (error) {
    await onError(error);
    return false;
  } finally {
    done?.();
  }
}
