import assert from "node:assert/strict";
import { test } from "node:test";

import "./ts-module-loader.mjs";
import "./dom-setup.mjs";
import "./fixtures/features-next-shims.mjs";

const { useQuery, useQueryClient } = await import("@tanstack/react-query");
const { act, renderHook, waitFor } = await import("@testing-library/react");
const { ApiError, NetworkError } = await import("../src/lib/api/v2/errors.ts");
const { PageQueries, SessionQueries } = await import("../src/lib/react/page-queries.tsx");
const { billingQuery } = await import("../src/features/billing/billing-query.ts");
const { portfolioQuery } = await import("../src/features/portfolio/public-portfolio-page.tsx");

for (const [error, attempts] of [
  [new NetworkError(), 3],
  ...[502, 503, 504].map((status) => [new ApiError(status, "unavailable"), 3]),
  ...[400, 401, 403, 404, 429, 500].map((status) => [new ApiError(status, "rejected"), 1]),
  [new DOMException("", "TimeoutError"), 1],
  [new DOMException("", "AbortError"), 1],
  [new TypeError("malformed"), 1],
]) {
  test(`조회 실패 ${error.status ?? error.name}는 총 ${attempts}번만 보낸다`, async (t) => {
    const { result, unmount } = renderHook(() => useQueryClient(), { wrapper: PageQueries });
    t.after(unmount);
    let count = 0;
    await assert.rejects(result.current.fetchQuery({
      ...billingQuery,
      retryDelay: 0,
      queryFn: () => { count++; throw error; },
    }), (caught) => caught === error);
    assert.equal(count, attempts);
  });
}

test("포트폴리오 주소가 바뀐 첫 그리기부터 앞 답을 숨기고 떠나면 요청을 취소한다", async (t) => {
  const first = { name: "첫 사람" };
  let signal;
  t.mock.method(globalThis, "fetch", async (url, options) => {
    if (url.endsWith("/one")) return Response.json(first);
    signal = options.signal;
    return new Promise(() => {});
  });
  const draws = [];
  const { result, rerender, unmount } = renderHook((pathname) => {
    const { data } = useQuery(portfolioQuery(pathname));
    draws.push(data);
    return data;
  }, { wrapper: PageQueries, initialProps: "/p/one" });
  t.after(unmount);
  await waitFor(() => assert.deepEqual(result.current?.portfolio, first));
  draws.length = 0;
  rerender("/p/two");
  assert.deepEqual(draws, [undefined]);
  assert.equal(signal.aborted, false);
  rerender(null);
  assert.equal(signal.aborted, true);
});

test("같은 구독 조회는 하나로 합치고 로그아웃하면 진행 중인 답과 저장된 답을 모두 버린다", async (t) => {
  const { setTokens, clearTokens } = await import("../src/lib/auth/token-store.ts");
  const { tokenPair } = await import("./fixtures/account-token.mjs");
  setTokens(tokenPair("first"));
  t.after(clearTokens);
  let count = 0;
  const late = Promise.withResolvers();
  t.mock.method(globalThis, "fetch", async () => ++count === 1 ? Response.json({ pro: true }) : late.promise);
  const { result, unmount } = renderHook(() => {
    const first = useQuery(billingQuery);
    const second = useQuery(billingQuery);
    return { client: useQueryClient(), first, second };
  }, { wrapper: SessionQueries });
  t.after(unmount);
  await waitFor(() => assert.equal(result.current.second.data?.pro, true));
  assert.equal(count, 1);
  const old = result.current.client;
  const pending = result.current.first.refetch();
  assert.equal(count, 2);
  await act(async () => clearTokens());
  assert.notEqual(result.current.client, old);
  assert.equal(result.current.first.data, undefined);
  await act(async () => {
    late.resolve(Response.json({ pro: true }));
    await pending;
  });
  await waitFor(() => assert.equal(old.getQueryCache().getAll().length, 0));
  assert.equal(result.current.second.data, undefined);
});
