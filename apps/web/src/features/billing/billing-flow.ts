// ACTTUB Pro 웹 결제의 순수 규칙 (SOMA-818). 화면 없이 테스트한다.
import type { BillingMe, BillingPlan } from "@/lib/api/v2/billing";

/** 웹 결제를 연 빌드인가. 꺼져 있으면 /pricing 은 심사용 흐름(/pg-review) 그대로다. */
export const WEB_BILLING_ENABLED = process.env.NEXT_PUBLIC_BILLING_WEB_ENABLED === "true";

/**
 * 웹 연 구독(SOMA-1068)을 고르게 하는 빌드인가. 웹 결제 빌드이고 NEXT_PUBLIC_BILLING_WEB_YEARLY_ENABLED 도 켜졌을 때만.
 * 꺼져 있으면 /pricing·내 계정·결과 화면은 월 구독만 말한다.
 */
export const WEB_YEARLY_ENABLED = WEB_BILLING_ENABLED && process.env.NEXT_PUBLIC_BILLING_WEB_YEARLY_ENABLED === "true";

/** 웹에서 고를 수 있는 요금제. 값은 서버 BillingRules 와 같다(부가세 포함). */
export const PLAN_OPTIONS: readonly { plan: BillingPlan; label: string; amount: number }[] = [
  { plan: "monthly", label: "월", amount: 3900 },
  { plan: "yearly", label: "연", amount: 32500 },
];

export function won(amount: number): string {
  return `${amount.toLocaleString("ko-KR")}원`;
}

/** 「월 3,900원」·「연 32,500원」. 연 구독 빌드가 아니면 언제나 「월」이다(꺼져 있을 때 문구가 바뀌지 않게). */
export function planPrice(plan: BillingPlan | undefined, amount: number, yearly = WEB_YEARLY_ENABLED): string {
  return `${yearly && plan === "yearly" ? "연" : "월"} ${won(amount)}`;
}

/** 시각을 한국 날짜(2026년 10월 28일)로. 읽지 못하면 null. */
export function koreanDate(iso: string | null | undefined): string | null {
  const date = new Date(iso ?? "");
  return Number.isNaN(date.getTime()) ? null : date.toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul", dateStyle: "long" });
}

/** 새 약관 결정 전이라 막혔고 배우가 시트를 닫았을 때 보이는 말. 다시 누르면 시트가 다시 뜬다. */
export const CONSENT_REQUIRED_MESSAGE = "새 약관 동의가 필요해요.";

/** 결제 창을 열지 못한 까닭과 그때 보일 말. */
const START_MESSAGE = {
  login_required: "결제하려면 앱 계정으로 로그인해 주세요.",
  unavailable: "결제를 준비하고 있어요. 시작하면 따로 안내해요.",
  already_subscribed: "이미 Pro를 이용하고 있어요.",
  payment_pending: "앞선 결제의 결과를 확인하고 있어요. 잠시 뒤 다시 시도해 주세요.",
  no_subscription: "이용 중인 구독이 없어요. 요금 안내에서 다시 구독해 주세요.",
  plan_unavailable: "연 구독은 아직 웹에서 결제할 수 없어요. 월 구독으로 시작해 주세요.",
  consent_required: `${CONSENT_REQUIRED_MESSAGE} 다시 누르면 동의 문서를 볼 수 있어요.`,
  error: "결제 창을 열지 못했어요. 잠시 뒤 다시 시도해 주세요.",
};
type StartOutcome = { kind: keyof typeof START_MESSAGE };

export function startMessage({ kind }: StartOutcome): string {
  return START_MESSAGE[kind];
}

type ErrorLike = { status?: number; code?: string; message?: string };

/** 서버가 403 consent_required 로 막았나. 시트를 닫았거나 띄우지 못한 경우다. */
export function isConsentRequired(error: unknown): boolean {
  const { status, code } = (error ?? {}) as ErrorLike;
  return status === 403 && code === "consent_required";
}

/** 서버 오류를 사용자에게 보일 상태로 가른다. */
export function startOutcomeOf(error: unknown): StartOutcome {
  const { status, code, message } = (error ?? {}) as ErrorLike;
  const reason = code ?? message;
  if (status === 401 || reason === "billing_member_required") return { kind: "login_required" };
  if (status === 404 || reason === "billing_unavailable") return { kind: "unavailable" };
  if (isConsentRequired(error)) return { kind: "consent_required" };
  // 아래 넷은 서버의 사유 코드가 곧 상태 이름이다.
  const named = (["already_subscribed", "payment_pending", "no_subscription", "plan_unavailable"] as const).find((kind) => kind === reason);
  return { kind: named ?? "error" };
}

/** 서버가 준 카드 등록 창 주소만 따라간다 — https 이거나 개발용 루프백만. */
export function safeCheckoutUrl(url: unknown): string | null {
  if (typeof url !== "string" || !URL.canParse(url)) return null;
  const { protocol, hostname, href } = new URL(url);
  const loopback = hostname === "localhost" || hostname === "127.0.0.1";
  return protocol === "https:" || (protocol === "http:" && loopback) ? href : null;
}

const RETURN_STATUSES = ["done", "failed", "unknown", "canceled", "invalid"] as const;
type ReturnStatus = (typeof RETURN_STATUSES)[number];

/** 결제 뒤 돌아온 주소의 status. 모르는 값이면 null. 결제 성립은 서버 /v2/billing/me 가 정한다. */
export function returnStatusOf(search: string): ReturnStatus | null {
  const value = new URLSearchParams(search).get("status");
  return RETURN_STATUSES.find((status) => status === value) ?? null;
}

type ResultView = {
  tone: "ok" | "wait" | "fail";
  title: string;
  body: string;
  /** 구독이 끝나 다시 구독할 곳으로 보낼까. */
  ended?: boolean;
};
const result = (tone: ResultView["tone"], title: string, body: string): ResultView => ({ tone, title, body });

/** 첫 결제의 결과 화면. paid 는 서버 /v2/billing/me 의 요금제·금액이고, 연 구독 빌드에서만 본문 앞에 붙인다. */
export function resultViewOf(
  status: ReturnStatus | null,
  pro: boolean,
  paid: Pick<BillingMe, "plan" | "amount"> | null = null,
  yearly = WEB_YEARLY_ENABLED,
): ResultView {
  if (pro) {
    const plan = yearly && paid ? `${planPrice(paid.plan, paid.amount, yearly)} 구독이에요. ` : "";
    return result("ok", "ACTTUB Pro 결제가 완료됐어요", `${plan}코칭과 대본 보관에 제한 없이 Pro를 이용해요.`);
  }
  switch (status) {
    case "unknown":
      return result(
        "wait",
        "결제 결과를 확인하고 있어요",
        "토스페이먼츠에서 결과를 받는 중이에요. 두 번 결제되지 않으니 잠시 뒤 이 화면을 새로 열어 주세요.",
      );
    case "done":
      return result("wait", "결제 결과를 확인하고 있어요", "잠시 뒤 이 화면을 새로 열어 주세요.");
    case "canceled":
      return result("fail", "결제를 취소했어요", "카드는 등록되지 않았고 결제도 되지 않았어요.");
    default:
      return result("fail", "결제하지 못했어요", "카드 한도나 정보를 확인한 뒤 다시 시도해 주세요. 다시 시도해도 두 번 결제되지 않아요.");
  }
}

/**
 * 카드 바꾸기의 결과 화면. status 의 뜻은 docs/specs/billing/subscription.md 「상태」의 표가 정본이다.
 * me 는 돌아온 뒤 다시 읽은 서버 상태이고, checking 은 아직 읽는 중인지다. 창을 닫고 돌아온 canceled 는 여기까지 오지 않는다.
 */
export function cardResultViewOf(status: ReturnStatus | null, me: BillingMe | null, checking: boolean): ResultView {
  if (status === "done" || (status === "unknown" && me?.status === "active")) {
    const card = me && cardName(me);
    return result("ok", "카드를 바꿨어요", card ? `이제 ${card}로 결제해요.` : "새 카드는 내 계정에서 볼 수 있어요.");
  }
  if (status === "unknown")
    return result("wait", "결제 결과를 확인하고 있어요", "카드는 바뀌었고, 밀린 결제의 결과를 받는 중이에요. 잠시 뒤 다시 확인해 주세요.");
  if (status !== "failed")
    return result("fail", "카드 등록 창이 닫혔어요", "바뀐 것은 없어요. 내 계정에서 카드 바꾸기를 다시 눌러 주세요.");
  if (checking) return result("wait", "결과를 확인하고 있어요", "구독 상태를 다시 읽고 있어요.");
  switch (me?.status) {
    case "past_due":
      return result(
        "fail",
        "결제하지 못했어요",
        `카드 한도나 유효기간을 확인해 주세요. ${koreanDate(me.next_billing_at) ?? "정해진 날짜"}에 다시 결제를 시도해요.`,
      );
    case "expired":
    case "none":
      return { ...result("fail", "구독이 끝났어요", "카드는 등록되지 않았어요. 다시 구독하면 바로 Pro를 쓸 수 있어요."), ended: true };
    default:
      return result(
        "fail",
        "카드를 바꾸지 못했어요",
        me ? "지금 카드는 그대로예요. 카드 정보를 확인한 뒤 다시 시도해 주세요." : "내 계정에서 구독 상태를 확인해 주세요.",
      );
  }
}

function cardName(me: BillingMe): string | null {
  return me.card_last4 ? `${me.card_company ?? "카드"} 끝자리 ${me.card_last4}` : null;
}

/** 내 계정 「구독」 칸에 보일 내용. */
type SubscriptionView = {
  title: string;
  lines: string[];
  /** 어디서 결제했는지(제목 옆 표시). */
  badge?: string;
  /** 금액·다음 결제일 한 줄. */
  summary?: string;
  /** 여기서 카드를 바꾸거나 해지할 수 있는가. 웹(토스)에서 결제했고 앞으로 결제할 것이 남은 구독이다. */
  cancelable: boolean;
  /** 요금 안내·구독 시작으로 보낼 링크를 보일까. */
  showPricing: boolean;
};
const subscription = (title: string, lines: string[], rest: Partial<SubscriptionView>): SubscriptionView => ({
  title,
  lines,
  cancelable: false,
  showPricing: false,
  ...rest,
});

const STORES = {
  apple: { store: "App Store", where: "아이폰 설정 › Apple 계정 › 구독" },
  google: { store: "Google Play", where: "Google Play 앱 › 프로필 › 결제 및 정기 결제 › 정기 결제" },
};

/** 서버 /v2/billing/me 를 화면 문장으로만 바꾼다. yearly 는 연 구독 빌드인가이고, 꺼져 있으면 문장이 월 그대로다. */
export function subscriptionViewOf(me: BillingMe, yearly = WEB_YEARLY_ENABLED): SubscriptionView {
  const price = planPrice(me.plan, me.amount, yearly);
  const until = koreanDate(me.period_end);
  const nextDate = koreanDate(me.next_billing_at);
  const next = nextDate && `다음 결제일 ${nextDate}`;
  const shown = (...lines: (string | null)[]) => lines.filter((line) => line !== null);

  if (me.provider === "apple" || me.provider === "google") {
    const { store, where } = STORES[me.provider];
    const how = `${store}에서 결제한 구독은 ${store}의 구독 관리(${where})에서 바꾸거나 해지할 수 있어요.`;
    return subscription("Pro", [how, "앱을 지워도 구독은 해지되지 않아요."], {
      badge: `${store}에서 결제`,
      summary: shown(price, next).join(" · "),
    });
  }
  if (me.provider === "toss") {
    const web = { badge: "웹에서 결제" };
    switch (me.status) {
      case "active":
        return subscription("Pro 이용 중", shown(`${price} 자동결제`, next, cardName(me)), { ...web, cancelable: true });
      case "canceled":
        return subscription(
          "해지 예정",
          [until ? `${until}까지 Pro를 쓰고, 그 뒤로는 결제되지 않아요.` : "다음 자동결제는 되지 않아요."],
          web,
        );
      case "past_due":
        // 서버는 재시도가 끝날 때까지 past_due 를 Pro 로 본다(billing.subscription 「상태」). period_end 는 이미 지난 날짜다.
        return subscription(
          "결제가 안 됐어요",
          [
            "카드 한도나 유효기간을 확인해 주세요. 하루에 한 번씩 세 번까지 다시 결제를 시도해요.",
            "그동안은 Pro를 그대로 쓸 수 있고, 모두 실패하면 구독이 끝나요.",
          ],
          { ...web, cancelable: true },
        );
      case "expired":
        return subscription("구독이 끝났어요", ["다시 구독하면 바로 Pro를 쓸 수 있어요."], { ...web, showPricing: true });
    }
  }

  const grant = koreanDate(me.grant_ends_at);
  if (me.pro && grant)
    return subscription("Pro 무료 이용 중", [`${grant}까지 Pro를 무료로 써요. 카드는 등록되지 않아요.`], { showPricing: true });
  const prices = PLAN_OPTIONS.map((option) => `${option.label} ${won(option.amount)}`).join(", ");
  return subscription("무료로 쓰고 있어요", [yearly ? `Pro는 ${prices}이에요.` : `Pro는 월 ${won(me.amount)}예요.`], { showPricing: true });
}

/** 해지를 누르기 전 확인 문장. past_due 를 해지하면 바로 expired 다(billing.subscription). */
export function cancelConfirmMessage(me: BillingMe): string {
  return me.status === "past_due"
    ? "결제가 안 된 구독이라 해지하면 바로 끝나요."
    : "해지하면 다음 자동결제가 되지 않아요. 이미 결제한 기간이 끝날 때까지는 Pro를 그대로 써요.";
}

/** 해지 결과 문장. 해지한 뒤의 서버 상태로 고른다 — past_due 를 해지했으면 expired 다. */
export function cancelDoneMessage(me: BillingMe): string {
  if (me.status === "expired") return "해지했어요. 구독이 끝났어요.";
  const until = koreanDate(me.period_end);
  return until ? `해지했어요. ${until}까지 Pro를 쓸 수 있어요.` : "해지했어요. 다음 자동결제는 되지 않아요.";
}
