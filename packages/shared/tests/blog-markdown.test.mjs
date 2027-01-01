import assert from "node:assert/strict";
import { test } from "node:test";

import { parseBlogMarkdown as parse } from "../src/blog-markdown.ts";

test("글 제목이 h1을 쓴다. 본문의 #과 ##은 h2, 나머지는 h3이고 끝의 #은 글자다", () => {
  const headings = parse("# 첫째\n## 둘째 ##\n### 셋째\n#### 넷째\n##### 다섯째\n###### 여섯째");
  assert.deepEqual(headings.map((node) => node.tag), ["h2", "h2", "h3", "h3", "h3", "h3"]);
  assert.deepEqual(headings[1].children, ["둘째 ##"]);
  assert.deepEqual(parse(" \t\n\u00a0"), []);
});

test("목록과 인용은 표시가 붙은 줄까지만 묶고 들여쓴 목록도 같은 깊이에 둔다", () => {
  const source = "- a\n  * b\n1. c\nd\n> 한 줄\n> 두 줄\n마지막\n---";
  const blocks = parse(source);
  assert.deepEqual(blocks.map((node) => node.tag), ["ul", "ol", "p", "blockquote", "p", "hr"]);
  assert.deepEqual(blocks[0].children.map((item) => item.children), [["a"], ["b"]]);
  assert.deepEqual(blocks[3].children, ["한 줄 두 줄"]);
  for (const mark of ["\r\n", "\r", "\u2028", "\u2029"]) {
    assert.deepEqual(parse(source.replaceAll("\n", mark)), blocks);
  }
});

test("문단을 이은 뒤 강조를 읽고, 강조와 코드 안의 공백은 보존한다", () => {
  const [paragraph, code, empty] = parse("  ** 첫 줄 \n  둘째 줄 **  \n` 안 `\n```js\n한 줄\n\n```\n```\n```");
  const [strong, space, inline] = paragraph.children;
  assert.equal(strong.tag, "strong");
  assert.deepEqual(strong.children, [" 첫 줄 둘째 줄 "]);
  assert.equal(space, " ");
  assert.deepEqual(inline.children, [" 안 "]);
  assert.deepEqual(code.children[0].children, ["한 줄\n"]);
  assert.deepEqual(empty.children[0].children, [""]);
});

test("링크나 그림을 겹쳐도 첫 닫는 괄호에서 끝난다", () => {
  const [image, tail] = parse("![가 [나](https://a.example/)](https://b.example/x=1/)")[0].children;
  assert.equal(image.tag, "img");
  assert.equal(image.attrs.src, "https://a.example/");
  assert.equal(image.attrs.alt, "가 [나");
  assert.equal(tail, "](https://b.example/x=1/)");
});
