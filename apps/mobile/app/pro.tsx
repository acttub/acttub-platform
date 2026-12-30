import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import * as WebBrowser from 'expo-web-browser';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Platform, Pressable, ScrollView, StyleSheet, Text, View, type ImageRequireSource } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { NavBackButton, NavHeader } from '@/components/app-header';
import { InviteProStrip } from '@/components/invite-card';
import { PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { SkeletonBlock } from '@/components/ui/skeleton';
import { Checkbox } from '@/components/ui/checkbox';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useStorePurchase } from '@/hooks/use-store-purchase';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import {
  paywallState,
  PRIVACY_URL,
  proFrom,
  purchaseOpen,
  TERMS_URL,
  type BillingMe,
  type ProFrom,
} from '@/lib/billing';
import { translate as t } from '@/lib/i18n';
import type { StorePlan } from '@/lib/store-billing';

type Context = {
  mascot: ImageRequireSource;
  title: string;
  benefits: readonly [string, string, string];
  /** 한도에 걸려 들어왔으면 맨 위 상자(마스코트 48 · 제목 · 설명)가 마스코트 96 자리를 대신한다. */
  hero: { mascot: ImageRequireSource; title: string; body: string } | null;
};

/** 들어온 곳마다 다른 위쪽 안내. 값은 번역 키다. */
const CONTEXT: Record<ProFrom, Context> = {
  default: {
    mascot: MASCOT.cheer,
    title: 'pro.titleDefault',
    benefits: ['pro.benefitUnlimited', 'pro.benefitModel', 'pro.benefitExtras'],
    hero: null,
  },
  coaching: {
    mascot: MASCOT.cheer,
    title: 'pro.titleCoaching',
    benefits: ['pro.benefitCoaching', 'pro.benefitModel', 'pro.benefitHabit'],
    hero: { mascot: MASCOT.coach, title: 'pro.coachingLimitTitle', body: 'pro.heroCoachingBody' },
  },
  script: {
    mascot: MASCOT.cheer,
    title: 'pro.titleScript',
    benefits: ['pro.benefitScripts', 'pro.benefitVoice', 'pro.benefitPron'],
    hero: { mascot: MASCOT.reading, title: 'pro.scriptLimitTitle', body: 'pro.heroScriptBody' },
  },
  pron: {
    mascot: MASCOT.cheer,
    title: 'pro.titlePron',
    benefits: ['pro.benefitPron', 'pro.benefitVoice', 'pro.benefitUnlimited'],
    hero: null,
  },
  sample_script: {
    mascot: MASCOT.cheer,
    title: 'pro.titleSampleScript',
    benefits: ['pro.benefitSampleScripts', 'pro.benefitScripts', 'pro.benefitVoice'],
    hero: { mascot: MASCOT.reading, title: 'pro.sampleScriptLimitTitle', body: 'pro.heroSampleScriptBody' },
  },
};

/**
 * ⑥ Pro · 안내(SOMA-818). 설정 「ACTTUB Pro」 줄과 무료 한도 팝업·발음 보고서의 Pro 안내가 연다(`from` 으로 들어온 곳을 받는다).
 * 서버가 앱 결제를 열어 두었고 아직 Pro 가 아닐 때만 요금제·[Pro 시작하기]·구매 복원을 그린다(스토어 구독). 요금제 카드에 스토어가 준
 * 현지화 가격·갱신 주기를, 그 아래 해지 방법·약관 링크를 둔다. 앱 안에서 웹 결제로 보내는 버튼·링크는 없다.
 */
export default function ProScreen() {
  const router = useRouter();
  const params = useLocalSearchParams<{ from?: string }>();
  const from = proFrom(params.from);
  const context = CONTEXT[from];
  const [me, setMe] = useState<BillingMe | null>(null);
  const reload = useCallback(() => {
    void api.billingMe().then(setMe).catch(() => undefined);
  }, []);
  useEffect(reload, [reload]);
  const [plan, setPlan] = useState<StorePlan>('yearly');
  const purchase = useStorePurchase({
    enabled: purchaseOpen(me),
    onPurchased: (bought) => logEvent('pro_purchase_done', { from, plan: bought }),
    onConfirmed: (confirmed) => {
      setMe(confirmed);
      router.replace('/pro-done');
    },
  });
  const state = paywallState(me, purchase);
  const selling = state.kind !== 'already_pro' && state.kind !== 'closed';
  // 판매할 수 있는 상태(앱 결제가 열려 있고 아직 Pro 가 아님)로 처음 확인됐을 때 한 번만 남긴다.
  const viewed = useRef(false);
  const canSell = purchaseOpen(me);
  useEffect(() => {
    if (!canSell || viewed.current) return;
    viewed.current = true;
    logEvent('pro_view', { from });
  }, [canSell, from]);
  // 연 구독이 기본이지만, 가격을 받아 보니 월만 있으면 월로 바꾼다.
  const { monthly: monthlyPrice, yearly: yearlyPrice } = purchase.prices;
  useEffect(() => {
    if (monthlyPrice && !yearlyPrice) setPlan('monthly');
  }, [monthlyPrice, yearlyPrice]);
  const planPrice = purchase.prices[plan];
  // 본문이 하단 고정 바 위 자리보다 길면(작은 화면·큰 글자) 압축 배치로 바꾼다(SOMA-1419): 기본 마스코트와 빈칸 최소 높이를 빼고
  // 친구 초대 띠를 요금제 바로 아래 스크롤 본문으로 옮겨, 첫 화면에 연·월 구독 카드와 가격이 가려지지 않게 한다. 한도에 걸려 들어온
  // 안내 상자는 들어온 이유라 남긴다. 한 번 바뀌면 이 화면에서는 되돌리지 않는다(줄어든 본문으로 다시 재면 배치가 왔다 갔다 한다).
  const [compact, setCompact] = useState(false);
  const fit = useRef({ view: 0, content: 0 });
  const measure = (part: 'view' | 'content', height: number) => {
    fit.current[part] = height;
    const { view, content } = fit.current;
    if (!compact && view > 0 && content > view + 1) setCompact(true);
  };

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader left={<NavBackButton phLabel="pro_back" onPress={() => router.back()} />} />
      <ScrollView
        contentContainerStyle={styles.body}
        testID="pro-body"
        onLayout={(e) => measure('view', e.nativeEvent.layout.height)}
        onContentSizeChange={(_w, h) => measure('content', h)}>
        {context.hero ? (
          <View style={styles.hero} testID="pro-hero">
            <Image source={context.hero.mascot} style={MASCOT_SIZE.card} contentFit="contain" cachePolicy="memory-disk" />
            <View style={styles.heroText}>
              <Text style={styles.heroTitle}>{t(context.hero.title)}</Text>
              <Text style={styles.heroBody}>{t(context.hero.body)}</Text>
            </View>
          </View>
        ) : (
          !compact && (
            <Image source={state.kind === 'already_pro' ? MASCOT.jump : context.mascot} style={styles.mascot} contentFit="contain"
              cachePolicy="memory-disk" testID="pro-mascot" />
          )
        )}
        <Text style={styles.title} accessibilityRole="header">{t(context.title)}</Text>
        <View style={styles.benefits}>
          {context.benefits.map((key) => (
            <View key={key} style={styles.benefit}>
              <Feather name="check" size={20} color={palette.blue} />
              <Text style={styles.benefitText}>{t(key)}</Text>
            </View>
          ))}
        </View>
        <View style={[styles.flex, compact && styles.flexCompact]} />
        {state.kind === 'already_pro' && (
          <View style={styles.alreadyPro}>
            <Text style={styles.alreadyProText}>{t('pro.alreadyPro')}</Text>
          </View>
        )}
        {state.kind === 'prices_failed' && <InlineError message={t('pro.pricesFailed')} />}
        {selling && state.kind !== 'prices_failed' && (
          <PlanPicker plan={plan} prices={purchase.prices} deal={purchase.deal} onPick={setPlan} disabled={state.kind === 'busy'} />
        )}
        {/* 압축 배치는 친구 초대 띠를 하단 고정 바 대신 요금제 바로 아래(스크롤 본문)에 둔다 — 고정 바가 요금 카드를 가린다(SOMA-1419). */}
        {compact && selling && canSell && <InviteProStrip proChecked />}
      </ScrollView>
      {selling && (
        <CtaBar>
          {/* 결제를 망설이는 자리의 다른 길 — 친구 초대(SOMA-1270). 무료 회원(canSell)이고 초대가 열려 있을 때만 보인다. */}
          {!compact && canSell && <InviteProStrip proChecked />}
          {state.kind === 'failed' && <InlineErrorLine message={state.message} />}
          {/* 해지 방법은 결제를 망설이는 자리, 결제 버튼 바로 위에 둔다. */}
          <Text style={styles.legalText}>{Platform.OS === 'ios' ? t('pro.cancelIos') : t('pro.cancelAndroid')}</Text>
          <PrimaryButton
            label={planPrice ? t(plan === 'yearly' ? 'pro.startYearly' : 'pro.startMonthly', { price: planPrice }) : t('pro.start')}
            loading={state.kind === 'busy'}
            loadingLabel={state.kind === 'busy' ? state.label : undefined}
            onPress={() => {
              logEvent('pro_purchase_tap', { from, plan });
              purchase.begin(plan);
            }}
            disabled={(state.kind !== 'ready' && state.kind !== 'failed' && state.kind !== 'busy') || !purchase.prices[plan]}
            phLabel={plan === 'yearly' ? 'pro_start_yearly' : 'pro_start'}
          />
          <View style={styles.links}>
            <LegalLink label={t('pro.restore')} onPress={purchase.restore} disabled={state.kind === 'busy'} />
            <Text style={styles.dot}>·</Text>
            <LegalLink label={t('pro.terms')} onPress={() => void WebBrowser.openBrowserAsync(TERMS_URL)} />
            <Text style={styles.dot}>·</Text>
            <LegalLink label={t('pro.privacy')} onPress={() => void WebBrowser.openBrowserAsync(PRIVACY_URL)} />
          </View>
        </CtaBar>
      )}
    </SafeAreaView>
  );
}

function LegalLink({ label, onPress, disabled }: { label: string; onPress: () => void; disabled?: boolean }) {
  return (
    // 글자 줄이 21이라 위아래 12씩 넓혀 누르는 자리를 44 넘게 둔다.
    <Pressable onPress={onPress} disabled={disabled} accessibilityRole="link" hitSlop={{ top: 12, bottom: 12, left: 6, right: 6 }}>
      <Text style={styles.link}>{label}</Text>
    </Pressable>
  );
}

const PLANS: { key: StorePlan; title: string }[] = [
  { key: 'yearly', title: 'pro.planYearly' },
  { key: 'monthly', title: 'pro.planMonthly' },
];

/**
 * 요금제 오른쪽 큰 글씨와 설명 줄. 두 요금제 모두 「월 ₩○○」로 크게 써서 바로 비교하게 하고, 연 구독의 실제 청구액(1년 가격)은
 * 설명 줄에 늘 보인다(iOS 심사). 월 환산을 모르면 오른쪽에 1년 가격, 설명에 「1년에 한 번 결제」를 둔다.
 */
function planAmount(key: StorePlan, price: string, perMonth: string | null): { main: string; desc: string } {
  if (key === 'monthly') return { main: t('pro.perMonth', { price }), desc: t('pro.billedMonthly') };
  if (perMonth) return { main: t('pro.perMonth', { price: perMonth }), desc: t('pro.planYearlyTotal', { price }) };
  return { main: price, desc: t('pro.billedYearly') };
}

/**
 * 연·월 요금제 고르기(기본 연, 연 가격이 없으면 월). 가격은 스토어가 준 현지화 값이고, 받는 동안은 가격 자리에 뼈대를 둔다. 가격을
 * 받았는데 오퍼링에 없는 요금제는 흐리게 두고 고를 수 없다. 연 구독 칸에는 월 구독 12번보다 아끼는 금액을 보인다.
 */
function PlanPicker({ plan, prices, deal, onPick, disabled }: {
  plan: StorePlan;
  prices: Record<StorePlan, string | null>;
  deal: { perMonth: string | null; off: number | null; save: string | null };
  onPick: (plan: StorePlan) => void;
  disabled: boolean;
}) {
  const priced = prices.monthly !== null || prices.yearly !== null;
  return (
    <View style={styles.plans} accessibilityRole="radiogroup">
      {PLANS.map((o) => {
        const selected = plan === o.key;
        const price = prices[o.key];
        const off = disabled || !price;
        const amount = price ? planAmount(o.key, price, deal.perMonth) : null;
        return (
          <Pressable key={o.key} onPress={() => onPick(o.key)} disabled={off} accessibilityRole="radio"
            accessibilityState={{ selected, disabled: off }}
            style={[styles.plan, selected && styles.planOn, priced && !price && styles.planDim]}>
            <Checkbox checked={selected} />
            <View style={styles.planBody}>
              <View style={styles.planHead}>
                <Text style={[styles.planTitle, selected && styles.planTitleOn]}>{t(o.title)}</Text>
                {o.key === 'yearly' && deal.off !== null && (
                  <Text style={styles.planTag}>{t('pro.planYearlyBadge', { off: deal.off })}</Text>
                )}
              </View>
              <Text style={styles.planDesc}>{amount?.desc ?? t(o.key === 'yearly' ? 'pro.billedYearly' : 'pro.billedMonthly')}</Text>
              {o.key === 'yearly' && price && deal.save !== null && (
                <Text style={styles.planSave}>{t('pro.planYearlySave', { amount: deal.save })}</Text>
              )}
            </View>
            {amount ? (
              <Text style={[styles.planAmount, selected && styles.planTitleOn]}>{amount.main}</Text>
            ) : (
              !priced && <SkeletonBlock width={72} height={14} radius={radius.xs} />
            )}
          </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  body: { flexGrow: 1, paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[4], gap: space[4] },
  flex: { flex: 1, minHeight: space[6] },
  flexCompact: { minHeight: 0 },
  hero: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    padding: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bgSubtle,
  },
  heroText: { flex: 1, gap: space[1] },
  heroTitle: { ...type.body1Bold, color: palette.text },
  heroBody: { ...type.body2, color: palette.textSub },
  mascot: { ...MASCOT_SIZE.empty, alignSelf: 'center', marginTop: space[6] },
  title: { ...type.title1, color: palette.text, textAlign: 'center' },
  benefits: { alignSelf: 'center', gap: space[3] },
  benefit: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  benefitText: { ...type.body1, color: palette.text },
  alreadyPro: {
    alignItems: 'center',
    padding: space[5],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bgSubtle,
  },
  alreadyProText: { ...type.body1Bold, color: palette.text },
  plans: { gap: space[3] },
  plan: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[4],
    paddingHorizontal: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bg,
  },
  // 테두리가 0.5 굵어진 만큼 안쪽을 줄여 고를 때 글자가 움직이지 않게 한다.
  planOn: {
    borderWidth: 1.5,
    borderColor: palette.blue,
    backgroundColor: palette.blueSoft,
    paddingVertical: space[4] - 0.5,
    paddingHorizontal: space[4] - 0.5,
  },
  planDim: { opacity: 0.5 },
  planBody: { flex: 1, gap: space[1] },
  planHead: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  planTitle: { ...type.body1Bold, color: palette.text },
  planTitleOn: { color: palette.blueDeep },
  // 고른 줄의 연한 파랑 바탕 위에서도 묻히지 않게 진한 파랑에 흰 글씨로 둔다.
  planTag: {
    ...type.micro,
    color: palette.onAccent,
    backgroundColor: palette.blueDeep,
    borderRadius: radius.full,
    paddingHorizontal: space[2],
    paddingVertical: 2,
    overflow: 'hidden',
  },
  planDesc: { ...type.body2, color: palette.textSub },
  planAmount: { ...type.title2, color: palette.text },
  planSave: { ...type.captionBold, color: palette.blueDeep },
  legalText: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
  links: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[1.5] },
  link: { ...type.body2Bold, color: palette.textSub },
  dot: { ...type.caption, color: palette.textDisabled },
});
