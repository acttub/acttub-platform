import { registerHooks } from "node:module";
import { fileURLToPath } from "node:url";
import { register } from "tsx/esm/api";

register({ tsconfig: fileURLToPath(new URL("../tsconfig.json", import.meta.url)) });

// 웹 패키지의 기본값은 CommonJS다. 테스트의 모듈 대역과 ?doc= 탭별 사본은 ESM으로 불러야 한다.
registerHooks({
  resolve(specifier, context, next) {
    const query = specifier.match(/(?<=\.tsx?)[?#].*$/)?.[0] ?? "";
    const resolved = next(specifier.slice(0, specifier.length - query.length), context);
    if (!/\.tsx?$/.test(resolved.url)) return resolved;
    return { ...resolved, url: resolved.url + query, format: "module" };
  },
});
