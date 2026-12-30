import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

import testStyle from "../../packages/shared/eslint/test-style.cjs";

const ALLOWED = [
  { file: "product-language-guard.test.mjs", expires: "2027-06-30", reason: "금지어가 src 전체(주석·변수 이름 포함)에 없는지 훑는다. 동작이 아니라 글자 규칙이다." },
  { file: "seo-noindex-guard.test.mjs", expires: "2027-06-30", reason: "모든 page.tsx 가 noindex 메타데이터를 내보내는지 본다. 페이지를 하나씩 렌더하지 않고 파일 목록으로 본다." },
  { file: "v2-module-surface.test.mjs", expires: "2027-06-30", reason: "모듈이 내보내지 않는 내부 심볼이 소스에 있는지 본다. 내보내지 않은 것은 import 로 볼 수 없다." },
];

const sourcePath = /^(?:(?:.*\/)?src(?!\/main\/)(?:\/.*)?|.*\.tsx?|.*next\.config.*)$/;
const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  {
    files: ["tests/**/*.test.mjs"],
    plugins: { acttub: { rules: { "test-style": testStyle(import.meta.dirname, sourcePath, ALLOWED) } } },
    rules: { "acttub/test-style": "error" },
  },
  // 지운 scripts/copy-ort.mjs 가 예전 체크아웃에 남긴 onnxruntime 사본. 우리 코드가 아니라 린트하지 않는다(SOMA-1330).
  globalIgnores(["public/ort/**"]),
]);

export default eslintConfig;
