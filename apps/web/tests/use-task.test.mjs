// 누르면 도는 일 하나(useTask). 결제, 해지, 로그아웃, 문의처럼 두 번 돌면 안 되는 단추가 함께 쓴다.
import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./dom-setup.mjs";

const { cleanup, renderHook } = await import("@testing-library/react");
const { useTask } = await import("../src/lib/react/use-task.ts");

afterEach(cleanup);

/** 부를 때마다 답을 손으로 정하는 일. */
function handWork() {
  const calls = [];
  const work = (...args) => new Promise((resolve, reject) => calls.push({ args, resolve, reject }));
  return { calls, work };
}

const shown = ({ current: { busy, error } }) => ({ busy, error });

test("다시 그려지기 전에 두 번 눌러도 한 번만 돌고, 새로 시작하면 앞의 오류를 지운다", async () => {
  const { calls, work } = handWork();
  const { result } = renderHook(() => useTask(work, "보내지 못했어요."));
  assert.deepEqual(shown(result), { busy: false, error: null });

  await react.act(async () => {
    result.current.run("a");
    result.current.run("b");
  });
  assert.deepEqual(calls.map((call) => call.args), [["a"]]);
  assert.deepEqual(shown(result), { busy: true, error: null });

  await react.act(async () => calls[0].reject(new Error("internal_error")));
  assert.deepEqual(shown(result), { busy: false, error: "보내지 못했어요." });

  await react.act(async () => void result.current.run("c"));
  assert.deepEqual(shown(result), { busy: true, error: null });
  await react.act(async () => calls[1].resolve());
  assert.deepEqual(shown(result), { busy: false, error: null });
});

test("화면에 보일 수 있는 말은 그대로 보이고, 함수를 주면 오류를 보고 고르며 null 이면 조용히 끝난다", async () => {
  const { calls, work } = handWork();
  const fixed = renderHook(() => useTask(work, "보내지 못했어요.")).result;
  await react.act(async () => void fixed.current.run());
  await react.act(async () => calls[0].reject(new Error("나이를 확인해 주세요.")));
  assert.equal(fixed.current.error, "나이를 확인해 주세요.");

  const chosen = renderHook(() => useTask(work, (cause) => (cause.code === "CANCEL" ? null : `코드 ${cause.code}`))).result;
  for (const [code, error] of [["CARD", "코드 CARD"], ["CANCEL", null]]) {
    await react.act(async () => void chosen.current.run());
    await react.act(async () => calls.at(-1).reject({ code }));
    assert.deepEqual(shown(chosen), { busy: false, error });
  }
});

test("다른 문서로 떠나는 일은 끝난 뒤에도 잠가 두고, reset 하면 풀려 다시 돌 수 있다", async () => {
  const { calls, work } = handWork();
  const { result } = renderHook(() => useTask(work, "열지 못했어요."));
  await react.act(async () => void result.current.run());
  await react.act(async () => calls[0].resolve("leaving"));
  await react.act(async () => void result.current.run());
  assert.equal(result.current.busy, true);
  assert.equal(calls.length, 1);

  react.act(() => result.current.reset());
  assert.equal(result.current.busy, false);
  await react.act(async () => void result.current.run());
  assert.equal(calls.length, 2);
});
