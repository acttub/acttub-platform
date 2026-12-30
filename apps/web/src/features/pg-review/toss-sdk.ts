// 토스페이먼츠 결제 SDK v2(공식 https://docs.tosspayments.com/sdk/v2/js/payment). 카드 정보는
// 토스 화면에서만 입력되고 ACTTUB 화면은 받지 않는다.
const SDK_URL = "https://js.tosspayments.com/v2/standard";
const LOAD_TIMEOUT_MS = 15_000;

type TossPayments = (clientKey: string) => {
  payment: (options: { customerKey: string }) => {
    requestBillingAuth: (request: { method: "CARD"; successUrl: string; failUrl: string }) => Promise<void>;
  };
};

declare global {
  interface Window {
    TossPayments?: TossPayments;
  }
}

let loading: Promise<TossPayments> | null = null;

/** SDK 스크립트를 한 번만 불러온다. 실패하면 다음 호출이 다시 시도한다. */
export function loadTossSdk(): Promise<TossPayments> {
  if (typeof window === "undefined") return Promise.reject(new Error("no window"));
  if (window.TossPayments) return Promise.resolve(window.TossPayments);
  loading ??= new Promise<TossPayments>((resolve, reject) => {
    const script = document.createElement("script");
    const finish = (failure: string) => {
      window.clearTimeout(timer);
      if (window.TossPayments) return resolve(window.TossPayments);
      script.remove();
      loading = null;
      reject(new Error(failure));
    };
    const timer = window.setTimeout(() => finish("sdk_timeout"), LOAD_TIMEOUT_MS);
    script.src = SDK_URL;
    script.async = true;
    script.onload = () => finish("sdk_missing");
    script.onerror = () => finish("sdk_load_failed");
    document.head.append(script);
  });
  return loading;
}
