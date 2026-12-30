/**
 * 브라우저 오류 수집 도구. 받는 순간 켜진다. 화면이 뜬 뒤에 따로 받는 조각이라 instrumentation-client.ts 와
 * global-error.tsx 가 `import()` 로만 부른다. 이름을 골라 가져와야 쓰지 않는 기능이 조각에 실리지 않는다.
 */
import { captureException, captureRouterTransitionStart, init } from "@sentry/nextjs";

import { sentryBaseOptions } from "./sentry-shared";

init(sentryBaseOptions);

export { captureException, captureRouterTransitionStart };
