import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./dom-setup.mjs";

const { cleanup, render, screen } = await import("@testing-library/react");
const { AppLink } = await import("../src/features/app-download/app-download-button.tsx");

afterEach(cleanup);

test("데스크톱에서는 두 스토어를 고르는 /app 으로 보낸다", () => {
  render(react.createElement(AppLink, { surface: "landing_hero" }, "앱 다운받기"));
  const link = screen.getByRole("link", { name: "앱 다운받기" });
  assert.equal(link.getAttribute("href"), "/app");
});
