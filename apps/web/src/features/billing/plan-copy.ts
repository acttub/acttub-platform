// 요금과 해지 안내의 원본. 요금·환불·고객센터·랜딩·앱 받기 화면이 같은 문장을 여기서 가져다 쓴다.
// 실제로 받는 금액은 서버(BillingRules)가 정하고 여기 값은 보여 주기만 한다. 둘이 같은지는 tests/plan-copy.test.mjs 가 본다.
import { PLAN_OPTIONS, WEB_YEARLY_ENABLED, won } from "./billing-flow";

const [monthly, yearly] = PLAN_OPTIONS;

/** 「3,900원」 */
export const MONTHLY_PRICE = won(monthly.amount);
/** 「32,500원」 */
export const YEARLY_PRICE = won(yearly.amount);

/** 웹에서 고를 수 있는 요금제와 결제 주기 한 줄. */
export const WEB_PLAN_NOTE = WEB_YEARLY_ENABLED
  ? "월 구독은 결제일부터 1개월마다, 연 구독은 1년마다 자동결제"
  : "웹은 월 구독 · 결제일부터 1개월마다 자동결제";

/** 연 구독을 어디서 살 수 있는지. */
export const YEARLY_NOTE = WEB_YEARLY_ENABLED
  ? `웹과 앱(App Store·Google Play) 모두 연 ${YEARLY_PRICE}(부가세 포함) 연 구독이 있어요`
  : `앱(App Store·Google Play)에서는 연 ${YEARLY_PRICE}(부가세 포함) 연 구독도 있어요`;

/** 자동결제를 해지한 뒤에도 남는 기간. */
export const CANCEL_KEEPS_PRO = "자동결제만 해지하면 현재 결제기간이 끝날 때까지 Pro를 이용할 수 있어요.";

/** 환불 기준을 한 번에 읽는 두 문장. 환불 화면의 표와 뜻이 같아야 한다. */
export const REFUND_SUMMARY =
  "결제 후 7일 이내에는 유료 기능을 쓰지 않았다면 전액, 썼다면 이용한 날짜만큼 빼고 환불해요. 7일이 지나면 이용한 날짜만큼 빼고, 남은 금액의 10%를 더 빼고 환불해요.";

export const CANCEL_FAQ = { q: "해지하면 바로 Pro를 못 쓰나요?", a: CANCEL_KEEPS_PRO } as const;
