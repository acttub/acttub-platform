import { JSDOM } from "jsdom";

// window 전체를 복사하면 performance가 재귀 호출되고 React 19 폼이 Node의 FormData를 잃는다.
export const { window } = new JSDOM("", { url: "http://localhost:3000/" });
for (const name of ["window", "document", "Node", "Element", "HTMLElement", "Text", "DocumentFragment", "location", "MutationObserver"]) {
  globalThis[name] = window[name];
}

globalThis.getComputedStyle = window.getComputedStyle.bind(window);

// React와 Testing Library는 브라우저 전역을 준비한 뒤에 불러온다.
globalThis.IS_REACT_ACT_ENVIRONMENT = true;
export const react = await import("react");
