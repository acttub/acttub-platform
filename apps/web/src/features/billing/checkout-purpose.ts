import { browserStorage } from "@/lib/browser-storage";
import type { CheckoutPurpose } from "@/lib/api/v2/billing";

const KEY = "acttub.billing.purpose";

/**
 * 토스에서 돌아온 결과 화면이 첫 결제였는지 카드 바꾸기였는지 가를 값. 돌아오는 주소에는 결과만 있다.
 * 카드사 앱을 거쳐 다른 탭으로 돌아올 수 있어 탭을 넘어 남는 저장소에 둔다. 창을 열 때마다 새로 적는다.
 */
export function rememberCheckoutPurpose(purpose: CheckoutPurpose): void {
  browserStorage("localStorage").setItem(KEY, purpose);
}

export function lastCheckoutPurpose(): CheckoutPurpose {
  return browserStorage("localStorage").getItem(KEY) === "change_card" ? "change_card" : "subscribe";
}
