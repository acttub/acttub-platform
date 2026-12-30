// 서버에서 하나를 읽는 일을 이 훅이 혼자 맡는다. 화면 아홉에서 걷어 온 것이라, 걷힌
// 아홉이 저마다 판정했던 것을 여기 한 곳에서 잰다 — 특히 그중 둘이 조용히 틀렸던 것
// (취소된 조회가 오류를 그린다)과, 이 훅이 **새로 여는** 위험(매 렌더 새로 서는 load).
import assert from "node:assert/strict";
import { afterEach, beforeEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./dom-setup.mjs";

const { act, cleanup, render, renderHook } = await import("@testing-library/react");
const { useResource } = await import("../src/lib/react/use-resource.ts");

const loads = [];
beforeEach(() => { loads.length = 0; });
afterEach(cleanup);

function useTestResource(key, served) {
  // 매번 새로 만든 load 함수 자체가 재조회를 일으키지 않아야 한다.
  return useResource(key, (asked, signal) => new Promise((resolve, reject) => {
    loads.push({ key: asked, signal, resolve, reject });
  }), "불러오지 못했어요.", served);
}

function renderResource(initialProps = "a", served) {
  const draws = [];
  const hook = renderHook((key) => {
    const resource = useTestResource(key, served);
    draws.push(resource);
    return resource;
  }, { initialProps });
  return { ...hook, draws };
}

const settle = (hand) => act(async () => hand());

const only = () => {
  assert.equal(loads.length, 1, `조회가 ${loads.length}건이다`);
  return loads[0];
};

test("아직 묻지 않는 자리는 idle 이고 조회를 띄우지 않는다", () => {
  function Idle() {
    return react.createElement("output", null, useTestResource(null).state);
  }
  const { container } = render(react.createElement(Idle));
  assert.equal(container.textContent, "idle");
  assert.equal(loads.length, 0);
});

test("첫 렌더부터 묻는 자리는 loading 으로 서고 그 키로 조회한다", () => {
  const probe = renderResource();
  assert.equal(probe.result.current.state, "loading");
  assert.equal(only().key, "a");
});

test("게이트가 열리는 순간에 묻는다", () => {
  const probe = renderResource(null);
  probe.rerender("a");
  assert.equal(probe.result.current.state, "loading");
  assert.equal(only().key, "a");
});

test("답이 오면 ready 가 되고 받은 시각을 함께 든다", async () => {
  const probe = renderResource();
  await settle(() => only().resolve("입시 정보"));
  const resource = probe.result.current;
  assert.equal(resource.state, "ready");
  assert.equal(resource.data, "입시 정보");
  // 프리렌더에는 서버 시각이 없다. 화면이 "마감 D-2" 를 재려면 답이 온 시각이 필요하다.
  assert.equal(typeof resource.receivedAt, "number");
});

test("실패하면 오류가 들고 온 말을 그대로 들고, 상태 코드로 가르는 화면을 위해 오류 원본도 든다", async () => {
  const probe = renderResource();
  const cause = new Error("입시 정보가 아직 없어요.");
  await settle(() => only().reject(cause));
  const resource = probe.result.current;
  assert.equal(resource.state, "failed");
  assert.equal(resource.message, "입시 정보가 아직 없어요.");
  assert.equal(resource.cause, cause);
});

test("읽을 말이 없는 실패는 부르는 자리가 준 문구로 돌아간다", async () => {
  const probe = renderResource();
  // 빈 message 를 그대로 그리면 화면에 아무 말도 뜨지 않는다. 인라인으로 적힌 넷이
  // 그랬다.
  await settle(() => only().reject(new Error("")));
  assert.equal(probe.result.current.message, "불러오지 못했어요.");
});

test("다시 물으면 같은 키로 한 번 더 조회하고, 그동안과 실패한 뒤에도 앞의 답을 든다", async () => {
  const probe = renderResource();
  await settle(() => only().resolve("가"));

  loads.length = 0;
  act(() => probe.result.current.retry());
  assert.equal(probe.result.current.state, "loading");
  assert.equal(probe.result.current.data, "가");
  assert.equal(only().key, "a");

  await settle(() => only().reject(new Error("")));
  assert.equal(probe.result.current.state, "failed");
  assert.equal(probe.result.current.data, "가");

  loads.length = 0;
  act(() => probe.result.current.retry());
  await settle(() => only().resolve("나"));
  assert.equal(probe.result.current.state, "ready");
  assert.equal(probe.result.current.data, "나");
});

test("서버가 실어 준 답이 있으면 묻지 않고, 다시 물을 때만 조회한다", async () => {
  const probe = renderResource("a", "서버가 준 답");
  assert.equal(probe.result.current.state, "ready");
  assert.equal(probe.result.current.data, "서버가 준 답");
  assert.equal(loads.length, 0);

  act(() => probe.result.current.retry());
  await settle(() => only().resolve("새 답"));
  assert.equal(probe.result.current.data, "새 답");
});

test("키가 바뀌면 옛 답을 버리고 그 자리에서 다시 묻는다", async () => {
  const probe = renderResource();
  await settle(() => only().resolve("가"));
  assert.equal(probe.result.current.state, "ready");

  loads.length = 0;
  probe.rerender("b");

  // 옛 답이 한 프레임도 남지 않는다 — 그것이 "남의 것을 든 화면" 이다.
  assert.equal(probe.result.current.state, "loading");
  assert.equal(probe.result.current.data, null);
  assert.equal(only().key, "b");
});

test("키가 바뀌면 앞의 조회를 취소한다", () => {
  const probe = renderResource();
  const first = only();
  probe.rerender("b");
  assert.equal(first.signal.aborted, true);
});

test("취소된 조회의 답은 화면을 바꾸지 않는다", async () => {
  const probe = renderResource();
  const first = only();
  probe.rerender("b");

  await settle(() => first.resolve("남의 것"));

  // 새 키의 답을 기다리는 중이어야 한다. 옛 답이 통과하면 "b" 를 물어 놓고 "a" 의
  // 내용을 그린다.
  assert.equal(probe.result.current.state, "loading");
});

test("취소된 조회의 실패는 오류를 그리지 않는다", async () => {
  const probe = renderResource();
  const first = only();
  probe.rerender("b");

  // memory-panel 이 이것을 걸러내지 않아, 화면을 떠나며 취소된 조회가 "지금은 불러오지
  // 못했어요" 를 그렸다.
  await settle(() => first.reject(new Error("취소되었습니다.")));

  assert.equal(probe.result.current.state, "loading");
});

test("게이트가 닫히면 idle 로 돌아가고 조회를 취소한다", () => {
  const probe = renderResource();
  const first = only();
  probe.rerender(null);

  assert.equal(probe.result.current.state, "idle");
  assert.equal(first.signal.aborted, true);
});

test("언마운트가 진행 중인 조회를 취소한다", () => {
  const probe = renderResource();
  const first = only();
  probe.unmount();
  assert.equal(first.signal.aborted, true);
});

test("언마운트 뒤에 온 답은 렌더를 일으키지 않는다", async () => {
  const probe = renderResource();
  const first = only();
  probe.unmount();

  const rendered = probe.draws.length;
  await settle(() => first.resolve("늦게 온 답"));

  assert.equal(probe.draws.length, rendered);
});

test("load 가 매 렌더 새 함수여도 다시 묻지 않는다", () => {
  // 이 훅이 **새로 여는** 위험이다. 옛 코드는 의존성을 손으로 적었으므로 이런 자리가
  // 없었다. load 를 의존성에 실으면 렌더마다 조회를 다시 띄우고 자기 앞의 것을 취소한다.
  const probe = renderResource();
  const first = only();
  probe.rerender("a");
  probe.rerender("a");
  probe.rerender("a");

  assert.equal(loads.length, 1);
  assert.equal(first.signal.aborted, false);
});

test("같은 키로 다시 렌더해도 답이 그대로 남는다", async () => {
  const probe = renderResource();
  await settle(() => only().resolve("가"));
  probe.rerender("a");

  assert.equal(probe.result.current.state, "ready");
  assert.equal(probe.result.current.data, "가");
  assert.equal(loads.length, 1);
});
