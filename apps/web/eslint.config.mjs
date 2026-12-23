import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  // 지운 scripts/copy-ort.mjs 가 예전 체크아웃에 남긴 onnxruntime 사본. 우리 코드가 아니라 린트하지 않는다(SOMA-1330).
  globalIgnores(["public/ort/**"]),
]);

export default eslintConfig;
