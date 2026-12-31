/** 로그인 양식은 로그인 전에도 읽는다. 비밀번호 한 칸이면 되므로 그보다 훨씬 큰 본문은 메모리에 쌓지 않고 끊는다. */
export const MAX_FORM_BYTES = 8 * 1024

/** 양식이 너무 크다. src/middleware.ts 가 413 으로 바꾼다. */
export class FormTooLarge extends Error {}

export async function readForm(request: Request): Promise<FormData> {
  const chunks: Uint8Array<ArrayBuffer>[] = []
  let size = 0
  const reader = request.body?.getReader()
  while (reader) {
    const { done, value } = await reader.read()
    if (done) break
    size += value.byteLength
    // 여기서 스트림을 취소하면 연결이 끊겨 413 을 돌려주지 못한다. 남은 본문은 응답 뒤에 Node 가 버린다.
    if (size > MAX_FORM_BYTES) throw new FormTooLarge()
    chunks.push(value)
  }
  return new Response(new Blob(chunks), { headers: { 'Content-Type': request.headers.get('content-type') ?? '' } }).formData()
}
