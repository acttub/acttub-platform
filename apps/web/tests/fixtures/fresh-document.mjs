// 문서(탭)를 새로 연 것을 흉내 낸다. `?doc=이름` 을 붙여 불러온 모듈은 거기서 이어 부르는 앱 소스까지 모두 새 사본이라
// 메모리에 든 것이 비어 있다. 브라우저 저장소(window)는 같이 쓴다. ts-module-loader.mjs 뒤에 불러온다.
import { registerHooks } from "node:module";

registerHooks({
  resolve(specifier, context, nextResolve) {
    const resolved = nextResolve(specifier, context);
    const doc = context.parentURL?.match(/\?doc=\w+$/)?.[0];
    if (!doc || !resolved.url.includes("/apps/web/src/") || resolved.url.includes("?")) return resolved;
    return { ...resolved, url: `${resolved.url}${doc}` };
  },
});

/** `src/` 아래 모듈을 그 문서의 것으로 불러온다. */
export const openIn = (doc, file) => import(new URL(`../../src/${file}?doc=${doc}`, import.meta.url).href);
