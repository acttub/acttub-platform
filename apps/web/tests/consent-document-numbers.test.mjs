// 동의 문서의 번호 목록은 화면에서도 원문과 같은 번호로 보인다. 목록 사이에 다른 줄이 끼면 브라우저가 번호를
// 1부터 다시 세어 「3항」을 가리키는 문장이 어긋날 수 있어, 발행 중인 문서를 모두 그려 견준다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./mount-probe.mjs";

const { cleanup, render } = await import("@testing-library/react");
const { ConsentMarkdown } = await import("../src/features/consent/consent-markdown.tsx");

const docs = new URL("../../api/src/main/resources/consent-docs/", import.meta.url);
const read = (file) => readFileSync(new URL(file, docs), "utf8");
const files = [...JSON.parse(read("manifest.json")).map(({ file }) => file), "privacy_policy.md"];

const plain = (text) => text.replace(/[*`_]|\[([^\]]+)\]\([^)]*\)/g, "$1").replace(/\s+/g, " ").trim();

const written = (source) =>
  [...source.matchAll(/^[ \t]*(\d+)[.)][ \t]+(.*)$/gm)].map(([, number, text]) => `${number}. ${plain(text)}`);

function shown(source) {
  const { container } = render(react.createElement(ConsentMarkdown, { source }));
  return [...container.querySelectorAll("ol > li")].map((item) => {
    const own = [...item.childNodes].filter((node) => !["OL", "UL"].includes(node.nodeName));
    const number = item.parentElement.start + [...item.parentElement.children].indexOf(item);
    return `${number}. ${plain(own.map((node) => node.textContent).join(""))}`;
  });
}

afterEach(cleanup);

test("발행 중인 동의 문서의 번호 목록은 원문 번호 그대로 보인다", () => {
  let counted = 0;
  for (const file of files) {
    const source = read(file);
    assert.deepEqual(shown(source), written(source), file);
    counted += written(source).length;
  }
  assert.ok(counted > 0);
});
