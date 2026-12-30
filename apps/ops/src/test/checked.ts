/** 값을 검사해 본문을 만드는 함수가 거절하면 그 글을, 아니면 만든 본문을 한 모양으로 준다. */
export const checked = <Args extends unknown[], Body>(build: (...args: Args) => Body) => (...args: Args) => {
  try {
    return { ok: true as const, body: build(...args) }
  } catch (error) {
    return { ok: false as const, error: (error as Error).message }
  }
}
