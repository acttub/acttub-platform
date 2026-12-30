/**
 * 앱 안의 Pro 구매(App Store·Play 스토어 구독, SOMA-818 2단계) — RevenueCat SDK 로 스토어 결제를 열고, 끝나면 서버에 동기화를
 * 부탁한다(POST /v2/billing/store/sync, 재시도). Pro 인지는 언제나 서버 응답이 정한다. 앱 안에서 웹 결제로 보내는 경로는 두지
 * 않는다(Apple 규정).
 *
 * - 구매자 연결: RevenueCat app user id = 우리 user id(lib/revenuecat identify).
 * - 상품: RevenueCat current offering 의 월($rc_monthly)·연($rc_annual) 패키지. 오퍼링에 없는 요금제는 고를 수 없다.
 * - 구매 복원: RevenueCat restorePurchases 뒤 서버 동기화.
 * - 구독 관리: 스토어의 구독 관리 화면으로 보낸다.
 */
import * as Application from 'expo-application';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Linking, Platform } from 'react-native';
import type { PurchasesOffering } from 'react-native-purchases';

import { useLatestRef } from '@/hooks/use-latest-ref';
import { turnOffAdsFor } from '@/lib/ads-off';
import { api } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import type { BillingMe } from '@/lib/billing';
import { translate as t } from '@/lib/i18n';
import { identify, Purchases, revenueCatAvailable } from '@/lib/revenuecat';
import { runTask } from '@/lib/run-task';
import {
  ANDROID_PACKAGE,
  confirmMessage,
  planPackage,
  planPrices,
  yearlyDeal,
  purchaseCancelled,
  purchasePending,
  syncPurchase,
  type ConfirmResult,
  type StorePlan,
} from '@/lib/store-billing';

/** 서버에 RevenueCat 상태를 다시 읽어 달라고 한다(재시도 포함). */
export function syncStore(expectPro: boolean): Promise<ConfirmResult> {
  return syncPurchase({ sync: () => api.syncStorePurchases(), expectPro });
}

/**
 * 스토어의 구독 관리 화면 — iOS 는 App Store 구독 관리, Android 는 Play 스토어 정기 결제. Android 는 상품(월·연)을 알 때만 그 구독
 * 상세로 바로 가고, 모르면 이 앱의 정기 결제 목록을 연다(어느 요금제를 샀는지 앱이 모를 수 있다).
 */
export async function openStoreSubscriptions(productId?: string): Promise<void> {
  const packageName = Application.applicationId ?? ANDROID_PACKAGE;
  if (Platform.OS === 'android') {
    await Linking.openURL(
      productId
        ? `https://play.google.com/store/account/subscriptions?sku=${productId}&package=${packageName}`
        : `https://play.google.com/store/account/subscriptions?package=${packageName}`,
    );
    return;
  }
  await Linking.openURL('https://apps.apple.com/account/subscriptions');
}

type Options = {
  /** 켜져 있을 때만 스토어에 연결한다(서버가 앱 결제를 열었고 아직 Pro 가 아닐 때). */
  enabled: boolean;
  /** 서버가 Pro 를 확인했을 때. 그사이 화면을 떠났으면 부르지 않는다. */
  onConfirmed: (me: BillingMe) => void;
  /** 결제(복원 제외)를 서버가 Pro 로 확인했을 때. onConfirmed 바로 앞에 한 번 부른다. */
  onPurchased?: (plan: StorePlan) => void;
};

export function useStorePurchase({ enabled, onConfirmed, onPurchased }: Options) {
  const { user } = useAuth();
  const userId = user?.id ?? null;
  const ready = enabled && !!userId && revenueCatAvailable();
  const [offering, setOffering] = useState<PurchasesOffering | null>(null);
  const [status, setStatus] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const latestRef = useLatestRef({ userId, onConfirmed, onPurchased });
  const running = useRef(false);
  const onScreen = useRef(true);
  useEffect(() => {
    onScreen.current = true;
    return () => {
      onScreen.current = false;
    };
  }, []);

  useEffect(() => {
    if (!ready || !userId) return;
    let alive = true;
    void runTask(
      async () => {
        await identify(userId);
        const { current } = await Purchases.getOfferings();
        if (alive) setOffering(current);
      },
      () => { if (alive) setError(t('pro.errStore')); },
    );
    return () => {
      alive = false;
    };
  }, [ready, userId]);

  // 복원은 상품을 고르지 않는다. 두 경로 모두 스토어 다음에 서버가 확인해야 끝난다.
  const start = useCallback(async (plan: StorePlan | null) => {
    if (!ready || !userId || running.current) return;
    const pkg = plan === null ? null : planPackage(offering, plan);
    if (plan && !pkg) return;
    running.current = true;
    setError(null);
    setStatus(t(plan ? 'pro.opening' : 'pro.restoring'));
    const finish = (message: string | null) => {
      running.current = false;
      setStatus(null);
      setError(message);
    };

    const ok = await runTask(
      async () => {
        await identify(userId);
        if (pkg) await Purchases.purchasePackage(pkg);
        else await Purchases.restorePurchases();
      },
      (reason) => {
        if (plan && purchaseCancelled(reason)) finish(null);
        else if (plan && purchasePending(reason)) finish(confirmMessage({ outcome: 'pending' }));
        else finish(t('pro.errStore'));
      },
    );
    if (!ok) return;
    if (plan) setStatus(t('pro.confirming'));
    const result = await syncStore(plan !== null);
    const confirmed = result.outcome === 'confirmed' && result.me;
    // 결제 자체는 화면을 떠나도 기록한다. 복원은 구매 수에 넣지 않는다.
    if (confirmed && plan) latestRef.current.onPurchased?.(plan);
    finish(confirmMessage(result));
    if (!confirmed) return;
    if (confirmed.pro) turnOffAdsFor(latestRef.current.userId);
    if (onScreen.current) latestRef.current.onConfirmed(confirmed);
  }, [ready, userId, offering, latestRef]);

  const begin = useCallback((plan: StorePlan = 'monthly') => void start(plan), [start]);
  const restore = useCallback(() => void start(null), [start]);
  const manage = useCallback(() => {
    void openStoreSubscriptions().catch(() => setError(t('pro.errStore')));
  }, []);

  // 스토어가 준 한 상품 목록에서 가격과 연 구독 할인액을 함께 계산한다.
  const prices = useMemo(() => planPrices(offering), [offering]);
  const deal = useMemo(() => yearlyDeal(offering), [offering]);
  return { prices, deal, busy: status !== null, status, error, begin, restore, manage };
}
