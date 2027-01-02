import type { APIRoute } from 'astro'

/** 화면의 단추를 누른 것처럼 주소를 부르고 [상태, 답] 을 준다. */
export async function press(run: APIRoute, body: unknown, origin = 'https://ops.example.com'): Promise<[number, any]> {
  const url = new URL('https://ops.example.com/ops/x.json')
  const response = await run({ url, request: new Request(url, { method: 'POST', headers: { origin }, body: JSON.stringify(body) }) } as never) as Response
  return [response.status, await response.json()]
}
