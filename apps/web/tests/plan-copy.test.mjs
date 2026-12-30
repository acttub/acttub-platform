// 요금 숫자와 해지 안내는 plan-copy.ts 한 곳에서 나온다. 실제로 받는 금액은 서버가 정하므로 둘이 같은지 본다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import { react } from "./mount-probe.mjs";
import "./fixtures/features-next-shims.mjs";

// 연 구독을 켠 빌드에서만 바뀌는 문장을 본다. 끈 빌드의 문장은 pro-ui.test.mjs 가 본다.
process.env.NEXT_PUBLIC_BILLING_WEB_ENABLED = "true";
process.env.NEXT_PUBLIC_BILLING_WEB_YEARLY_ENABLED = "true";

const { cleanup, render } = await import("@testing-library/react");
const { PLAN_OPTIONS } = await import("../src/features/billing/billing-flow.ts");
const { CANCEL_FAQ } = await import("../src/features/billing/plan-copy.ts");
const { FAQ, NOTICES } = await import("../src/features/help/help-content.ts");
const { default: PricingPage } = await import("../src/app/pricing/page.tsx");
const { default: RefundPage } = await import("../src/app/refund/page.tsx");

afterEach(cleanup);

test("화면에 적는 금액은 서버가 결제하는 금액과 같다", () => {
  const rules = readFileSync(
    new URL("../../api/modules/billing/src/main/java/com/acttub/actingapi/billing/billing/domain/BillingRules.java", import.meta.url),
    "utf8",
  );
  const amountOf = (name) => Number(rules.match(new RegExp(`long ${name} = (\\d+)L;`))?.[1]);
  assert.deepEqual(
    PLAN_OPTIONS.map(({ plan, amount }) => [plan, amount]),
    [["monthly", amountOf("AMOUNT")], ["yearly", amountOf("YEARLY_AMOUNT")]],
  );
});

test("웹 연 구독을 켜면 고객센터·요금·환불 화면이 모두 웹에도 연 구독이 있다고 말한다", () => {
  const help = [...NOTICES.map((notice) => notice.body), ...FAQ.flatMap((category) => category.items.map((item) => item.a))].join("\n");
  const pricing = render(react.createElement(PricingPage)).container.textContent;
  cleanup();
  const refund = render(react.createElement(RefundPage)).container.textContent;
  for (const text of [help, pricing, refund]) {
    assert.match(text, /32,500원/);
    assert.doesNotMatch(text, /앱\(App Store·Google Play\)에서는 연|웹은 월 구독만|연 구독은 앱에서만/);
  }
});

test("해지 뒤에도 남는 기간을 요금·환불·고객센터가 같은 문장으로 답한다", () => {
  const answer = FAQ.flatMap((category) => category.items).find((item) => item.q === CANCEL_FAQ.q)?.a;
  assert.equal(answer, CANCEL_FAQ.a);
  assert.ok(render(react.createElement(PricingPage)).container.textContent.includes(CANCEL_FAQ.a));
  cleanup();
  assert.ok(render(react.createElement(RefundPage)).container.textContent.includes(CANCEL_FAQ.a));
});

test("환불을 짧게 설명하는 세 곳이 환불 화면의 표와 같은 기준을 말한다", () => {
  const refund = render(react.createElement(RefundPage)).container;
  const rules = Object.fromEntries(
    [...refund.querySelectorAll("section[aria-labelledby=refund-title] dt")].map((dt) => [dt.textContent, dt.nextSibling.textContent]),
  );
  // 표의 세 줄을 그대로 이어 붙이면 짧은 설명이 된다. 표나 설명 한쪽만 고치면 어긋난다.
  const expected =
    `결제 후 7일 이내에는 유료 기능을 쓰지 않았다면 ${rules["결제 후 7일 이내, 유료 기능을 쓰지 않았을 때"].replace(" 환불", "")}, ` +
    `썼다면 ${rules["결제 후 7일 이내, 유료 기능을 썼을 때"]}해요. 7일이 지나면 ${rules["결제 후 7일이 지났을 때"]}해요.`;
  const summary = refund.querySelector("section[aria-label='핵심 요약']").textContent;
  cleanup();
  const pricing = render(react.createElement(PricingPage)).container.textContent;
  const help = FAQ.flatMap((category) => category.items).find((item) => item.q === "환불은 어떻게 계산하나요?").a;
  for (const text of [summary, pricing, help]) assert.ok(text.includes(expected), text);
});
