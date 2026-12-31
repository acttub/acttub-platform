import { createElement, type ReactNode } from "react";

import { type BlogNode, parseBlogMarkdown } from "@acttub/shared/blog-markdown";

function render(node: BlogNode, key?: number): ReactNode {
  if (typeof node === "string") return node;
  const { tag, attrs, children } = node;
  const props = { key, ...attrs };
  if (tag === "img" || tag === "hr") return createElement(tag, props);
  // HTML에 함께 실리는 React 데이터도 기존 글처럼 코드만 단일 값, 나머지는 배열로 둔다.
  const content = tag === "pre" || tag === "code" ? render(children[0]) : children.map((child, index) => render(child, index));
  return createElement(tag, props, content);
}

export function MarkdownView({ markdown }: { markdown: string }) {
  return parseBlogMarkdown(markdown).map((node, index) => render(node, index));
}
