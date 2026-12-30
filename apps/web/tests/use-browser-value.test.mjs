// 브라우저에서만 아는 값(useBrowserValue). 미리 만든 HTML 에는 그 값이 없어야 첫 그리기가 어긋나지 않는다.
import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./dom-setup.mjs";

const { cleanup, render, screen } = await import("@testing-library/react");
const { renderToString } = await import("react-dom/server");
const { useBrowserValue } = await import("../src/lib/react/use-browser-value.ts");

afterEach(cleanup);

test("서버와 첫 그리기에서는 null 이고, 브라우저에서 읽은 값으로 바뀐 뒤 구독한 변화도 따라간다", () => {
  let value = "처음";
  let notify;
  const subscribe = (onChange) => {
    notify = onChange;
    return () => {};
  };
  const drawn = [];
  function Value() {
    const now = useBrowserValue(() => value, subscribe);
    drawn.push(now);
    return react.createElement("p", null, String(now));
  }

  const html = renderToString(react.createElement(Value));
  assert.equal(html, "<p>null</p>");

  const container = document.body.appendChild(document.createElement("div"));
  container.innerHTML = html;
  drawn.length = 0;
  render(react.createElement(Value), { container, hydrate: true });
  assert.equal(drawn[0], null, "미리 만든 HTML 과 같은 값으로 시작한다");
  assert.ok(screen.getByText("처음"));

  value = "바뀜";
  react.act(() => notify());
  assert.ok(screen.getByText("바뀜"));
});
