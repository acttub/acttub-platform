/**
 * 브라우저 쪽 Sentry 진입점. Next가 앱 코드보다 먼저 이 파일을 실행한다.
 *
 * 파일 이름과 위치를 Next가 정해 두었다 — `src/instrumentation-client.ts`가 아니면
 * 아무 일도 일어나지 않는다. 옵션은 `lib/observability/sentry-shared.ts`에 있다.
 *
 * 수집 도구는 화면이 다 뜨고 한가할 때 받는다. 그 전에 오류가 나면 모아 두고 바로 받아, 도구가 window 에 건
 * 처리기로 그대로 다시 넘긴다 — 처음부터 켜져 있었을 때와 같은 모양(처리되지 않은 오류)으로 남는다.
 */
import { isSentryEnabled } from "@/lib/observability/sentry-shared";

type SentryBrowser = typeof import("@/lib/observability/sentry-browser");
let sentry: SentryBrowser | undefined;

if (isSentryEnabled()) {
  const early: (ErrorEvent | PromiseRejectionEvent)[] = [];
  let asked = false;

  const load = () => {
    if (asked) return;
    asked = true;
    // 못 받으면 수집 없이 간다. 여기서 던지면 그 거절이 다시 이 길로 들어온다.
    import("@/lib/observability/sentry-browser").then((loaded) => {
      sentry = loaded;
      stopListening();
      for (const event of early) {
        if ("reason" in event) window.onunhandledrejection?.(event);
        else window.onerror?.(event.message, event.filename, event.lineno, event.colno, event.error);
      }
    }, stopListening);
  };
  const keep = (event: ErrorEvent | PromiseRejectionEvent) => {
    early.push(event);
    load();
  };
  const stopListening = () => {
    window.removeEventListener("error", keep);
    window.removeEventListener("unhandledrejection", keep);
  };
  window.addEventListener("error", keep);
  window.addEventListener("unhandledrejection", keep);

  const loadWhenIdle = () => {
    if ("requestIdleCallback" in window) window.requestIdleCallback(load, { timeout: 3000 });
    else setTimeout(load, 1000);
  };
  if (document.readyState === "complete") loadWhenIdle();
  else window.addEventListener("load", loadWhenIdle, { once: true });
}

/**
 * App Router의 화면 전환을 이어 붙인다. 없으면 전환 도중 난 에러가 어느 화면에서
 * 시작됐는지 알 수 없다. Sentry가 꺼져 있어도 내보내야 한다 — Next가 이 이름을
 * 찾아 부른다. 도구를 받기 전의 전환은 넘기지 않는다.
 */
export const onRouterTransitionStart: SentryBrowser["captureRouterTransitionStart"] = (...transition) =>
  sentry?.captureRouterTransitionStart(...transition);
