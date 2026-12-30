/**
 * 앱 다운로드 링크를 하이드레이션 전에 잡는 스크립트(src/lib/app-download/bootstrap.ts)를 한 줄로 묶는다.
 *
 * 화면과 같은 규칙(store-links.ts)을 불러 쓰므로 규칙을 고치면 여기도 따라온다. 결과는 커밋하지 않고
 * dev·build·typecheck·test 가 앞에서 스스로 만든다. 오래된 인앱 브라우저도 읽도록 ES2017 로 낮춘다.
 */
import { writeFile } from "node:fs/promises";
import { build } from "rolldown";

const directory = "src/lib/app-download";
const { output } = await build({
  input: `${directory}/bootstrap.ts`,
  output: { format: "iife", minify: true },
  transform: { target: "es2017" },
  write: false,
});

await writeFile(
  `${directory}/bootstrap.generated.ts`,
  `// scripts/bundle-app-download.mjs 가 만든다. 직접 고치지 않는다.\nexport const APP_DOWNLOAD_BOOTSTRAP = ${JSON.stringify(output[0].code.trim())};\n`,
);
