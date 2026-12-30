/**
 * 앱 스토어 구독(App Store·Play 스토어, SOMA-818 2단계)의 순수 규칙. 결제는 RevenueCat SDK(react-native-purchases)가 하고
 * (lib/revenuecat.ts, hooks/use-store-purchase), 이 파일은 SDK 없이 값만 다룬다 — 오퍼링에서 월·연 패키지를 고르고, 구매·복원 뒤
 * 서버 동기화(POST /v2/billing/store/sync)를 재시도하며 결과를 사용자 문구로 바꾼다.
 *
 * Pro 인지는 언제나 서버가 정한다. 앱은 구매가 끝나면 서버에 「RevenueCat 에서 다시 읽어 달라」고 부탁하고, 서버 응답의 pro 로만
 * 화면을 바꾼다. 서버가 못 받으면 앱을 다시 열 때(복구) 또는 RevenueCat 웹훅이 반영한다.
 */
import type { PurchasesOffering, PurchasesPackage } from 'react-native-purchases';

import { errorCode, errorStatus } from './api-request.ts';
import type { BillingMe } from './billing.ts';
import { translate as t } from './i18n.ts';

export const ANDROID_PACKAGE = 'com.acttub.app';

export type StorePlatform = 'ios' | 'android';

/** RevenueCat 기본 패키지 식별자 — 월 $rc_monthly, 연 $rc_annual. */
const PLAN_PACKAGE_ID = { monthly: '$rc_monthly', yearly: '$rc_annual' } as const;
export type StorePlan = keyof typeof PLAN_PACKAGE_ID;

type Offering = PurchasesOffering | null | undefined;
type Product = PurchasesPackage['product'];

/** 오퍼링에서 요금제의 패키지를 고른다. 바로가기가 없으면 식별자로 찾는다. 없으면 null. */
export function planPackage(offering: Offering, plan: StorePlan) {
  if (!offering) return null;
  const shortcut = plan === 'yearly' ? offering.annual : offering.monthly;
  if (shortcut) return shortcut;
  return (offering.availablePackages ?? []).find((p) => p.identifier === PLAN_PACKAGE_ID[plan]) ?? null;
}

/** 요금제별 현지화 가격. 오퍼링에 없는 요금제는 null(고를 수 없다). */
export function planPrices(offering: Offering): Record<StorePlan, string | null> {
  return {
    monthly: planPackage(offering, 'monthly')?.product.priceString ?? null,
    yearly: planPackage(offering, 'yearly')?.product.priceString ?? null,
  };
}

export function hasPlanPrice(prices: ReturnType<typeof planPrices>) {
  return prices.monthly !== null || prices.yearly !== null;
}

/**
 * 연 구독의 월 환산 가격과 월 구독 대비 할인율 — 둘 다 스토어가 준 현지 통화 값으로 계산한다(원화 고정 문구는 다른 나라 스토어에서 틀린다).
 * 할인율은 부풀리지 않게 내림한다. 값이 없으면 null(문구를 감춘다).
 */
export function yearlyDeal(offering: Offering): { perMonth: string | null; off: number | null; save: string | null } {
  const month = planPackage(offering, 'monthly')?.product;
  const year = planPackage(offering, 'yearly')?.product;
  const off = month?.price && year?.price ? Math.floor((1 - year.price / (month.price * 12)) * 100) : null;
  return { perMonth: year?.pricePerMonthString ?? null, off: off !== null && off > 0 ? off : null, save: yearlySave(month, year) };
}

/**
 * 연 구독이 월 구독 12번보다 아끼는 금액(「1년에 ₩14,300 아껴요」). 스토어 통화 코드로 현지 통화 표기를 만든다.
 * 통화 코드·가격이 없거나 두 요금제 통화가 다르거나 아끼는 금액이 없으면 null(줄을 감춘다).
 */
function yearlySave(month: Product | undefined, year: Product | undefined): string | null {
  if (!month?.price || !year?.price || !year.currencyCode) return null;
  if (month.currencyCode && month.currencyCode !== year.currencyCode) return null;
  const save = month.price * 12 - year.price;
  if (!(save > 0)) return null;
  try {
    return new Intl.NumberFormat(undefined, { style: 'currency', currency: year.currencyCode }).format(save);
  } catch {
    return null;
  }
}

/** 플랫폼별 RevenueCat 공개 SDK 키. 비어 있으면 null — 그 빌드에서는 스토어 구매를 열지 않는다. */
export function revenueCatKey(platform: StorePlatform | null, keys: { ios?: string | null; android?: string | null }): string | null {
  const key = platform === 'ios' ? keys.ios : platform === 'android' ? keys.android : null;
  return key?.trim() || null;
}

/** RevenueCat SDK 오류 코드(PURCHASES_ERROR_CODE). 값은 SDK 의 문자열 그대로다. */
const RC_CANCELLED = '1';
const RC_PAYMENT_PENDING = '20';

/** 사용자가 스토어 결제창을 닫았는가. */
export function purchaseCancelled(error: unknown): boolean {
  const e = error as { userCancelled?: boolean | null; code?: unknown } | null;
  return e?.userCancelled === true || String(e?.code ?? '') === RC_CANCELLED;
}

/** 스토어가 결제를 아직 끝내지 않았는가(느린 결제 수단·보호자 승인 대기). */
export function purchasePending(error: unknown): boolean {
  return String((error as { code?: unknown } | null)?.code ?? '') === RC_PAYMENT_PENDING;
}

type ConfirmOutcome = 'confirmed' | 'none' | 'retry' | 'pending' | 'rejected';

export type ConfirmResult = { outcome: ConfirmOutcome; me?: BillingMe; code?: string | null };

type SyncDeps = {
  /** POST /v2/billing/store/sync */
  sync: () => Promise<BillingMe>;
  /** 방금 결제가 끝났다 — 서버가 아직 Pro 가 아니라고 하면 잠깐 뒤 다시 묻는다(RevenueCat 반영 지연). 복원이면 false. */
  expectPro: boolean;
  sleep?: (ms: number) => Promise<void>;
};

const RETRY_DELAYS_MS = [800, 2500];

/** 다시 시도할 만한 실패인가 — 연결 실패·서버 오류·요청 제한. 4xx 거절은 다시 보내도 같다. */
export function retryable(error: unknown): boolean {
  const status = errorStatus(error);
  return status === null || status >= 500 || status === 429;
}

/**
 * 서버에 RevenueCat 상태를 다시 읽어 달라고 하고 결과를 가른다. 서버가 Pro 라고 하면 confirmed. 네트워크·서버 오류는 몇 번 다시
 * 시도한 뒤 retry(앱을 다시 열 때 복구가 다시 묻는다). 결제 직후인데 서버가 아직 Pro 가 아니라고 하면 같은 간격으로 다시 묻고, 끝내
 * 아니면 retry. 복원인데 Pro 가 아니면 none. 그 밖의 거절(이미 웹으로 이용 중 등)은 rejected.
 */
export async function syncPurchase(deps: SyncDeps): Promise<ConfirmResult> {
  const sleep = deps.sleep ?? ((ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms)));
  for (let attempt = 0; ; attempt += 1) {
    try {
      const me = await deps.sync();
      if (me.pro) return { outcome: 'confirmed', me };
      if (!deps.expectPro) return { outcome: 'none', me };
      if (attempt >= RETRY_DELAYS_MS.length) return { outcome: 'retry', me };
    } catch (error) {
      const code = errorCode(error);
      if (!retryable(error)) return { outcome: 'rejected', code };
      if (attempt >= RETRY_DELAYS_MS.length) return { outcome: 'retry', code };
    }
    await sleep(RETRY_DELAYS_MS[attempt]);
  }
}

/** 확인되지 않은 결과를 사용자에게 보일 한 줄. confirmed 면 null. */
export function confirmMessage(result: ConfirmResult): string | null {
  if (result.outcome === 'confirmed') return null;
  if (result.outcome === 'none') return t('pro.restoreNone');
  if (result.outcome === 'pending') return t('pro.errPending');
  if (result.outcome === 'retry') return t('pro.errRetry');
  return result.code === 'already_subscribed' ? t('pro.errAlready') : t('pro.errGeneric');
}
