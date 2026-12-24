import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import * as Haptics from 'expo-haptics';
import { useRouter } from 'expo-router';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Platform, StyleSheet, Text, View } from 'react-native';
import Animated, { useAnimatedStyle, useReducedMotion, useSharedValue, withSequence, withTiming } from 'react-native-reanimated';

import { PRO_STOPS } from '@/components/home-plan-badge';
import { InviteLine } from '@/components/invite-card';
import { BandGradient } from '@/components/ui/band-gradient';
import { Button } from '@/components/ui/buttons';
import { DialogButtons, DialogCard, DialogModal, useAfterDialog } from '@/components/ui/dialog';
import { easing, motion } from '@/constants/motion';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { confirmReward, rewardedUnitFor } from '@/lib/ads';
import { nonPersonalizedAdsOnly } from '@/lib/ads-native';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { showRewarded } from '@/lib/full-screen-ad';
import { translate as t } from '@/lib/i18n';
import { newRequestId } from '@/lib/request-id';

const API_URL = process.env.EXPO_PUBLIC_API_URL;
/** 지급 확인 뒤 「+1」을 보여 주는 시간 — 움직임(fast+standard)이 끝나고 잠깐 머문 뒤 코칭을 다시 시작한다(SOMA-1258). */
const REWARD_SHOW_MS = motion.fast + motion.standard + motion.slow;

/** PRO 배지 — 디자인 시스템 pen 「PlanBadge/Pro」. 높이 28 알약, 그라데이션 + 왕관 14, micro `on-accent`. */
export function ProBadge() {
  return (
    <View style={styles.badge}>
      <BandGradient stops={PRO_STOPS} horizontal bands={16} />
      <MaterialCommunityIcons name="crown-outline" size={14} color={palette.onAccent} />
      <Text style={styles.badgeText}>{t('pro.badge')}</Text>
    </View>
  );
}

/**
 * 「오늘 무료 코칭 3회를 다 썼어요」 확인창. 서버가 429 free_daily_coaching_limit 을 줄 때만 뜬다(무료 한도 플래그가 꺼져 있으면
 * 서버가 이 코드를 보내지 않는다). [Pro 알아보기]는 코칭 한도에서 온 Pro 안내로, [내일 할게요]·바깥은 닫는다.
 *
 * onRewarded 를 주면 서버가 보상 가능이라고 할 때만 Pro 안내 아래에 「광고 보고 1회 더」가 보인다(SOMA-1067). 광고를 끝까지 보고
 * 서버 지급이 확인되면 그 자리에 「+1」을 짧게 보여 주고 성공 진동을 한 번 준 뒤(SOMA-1258) onRewarded 를 부른다 — 부르는 화면이
 * 코칭 시작을 다시 한다.
 *
 * 뜰 때 free_limit_shown, 고를 때 free_limit_action 을 한 번씩 남긴다(11/27). from 은 띄운 화면의 짧은 이름이다.
 */
export function CoachingLimitSheet({
  visible,
  onClose,
  from,
  onRewarded,
}: {
  visible: boolean;
  onClose: () => void;
  from: 'upload' | 'talk';
  onRewarded?: () => void;
}) {
  const router = useRouter();
  const reward = useRewardedCoaching(visible, onRewarded, from, true);
  const busy = reward.phase === 'loading' || reward.phase === 'confirming' || reward.phase === 'granted';
  const invite = useAfterDialog(onClose);
  const acted = useRef(false);
  useEffect(() => {
    if (!visible) return;
    acted.current = false;
    logEvent('free_limit_shown', { kind: 'coaching', from });
  }, [visible, from]);
  const act = (action: 'pro' | 'later' | 'close' | 'reward' | 'invite') => {
    if (acted.current) return;
    acted.current = true;
    logEvent('free_limit_action', { kind: 'coaching', action });
  };
  const dismiss = () => {
    act('close');
    onClose();
  };
  return (
    // 광고가 화면에 있는 동안만 확인창을 내린다. 광고가 닫히면 같은 상태(「확인하는 중…」)로 다시 보인다.
    <DialogModal
      visible={visible && reward.phase !== 'watching'}
      onRequestClose={dismiss}
      onBackdropPress={busy ? undefined : dismiss}
      onDismissed={() => {
        invite.onDismissed();
        reward.onDialogDismissed();
      }}>
      <DialogCard title={t('pro.coachingLimitTitle')} message={t('pro.coachingLimitBody')}>
        <DialogButtons
          cancelLabel={t('pro.coachingLimitLater')}
          onCancel={() => {
            act('later');
            onClose();
          }}
          confirmLabel={t('pro.explore')}
          confirmDisabled={busy}
          onConfirm={() => {
            act('pro');
            onClose();
            router.push({ pathname: '/pro', params: { from: 'coaching' } });
          }}
        />
        <RewardMore
          reward={reward}
          onPress={() => {
            act('reward');
            void reward.start();
          }}
        />
        {/* 버튼 아래 가운데 친구 초대 한 줄(SOMA-1270). 누르면 확인창을 닫고 공유 시트를 연다. 광고를 확인하는 동안은 막는다. */}
        <InviteLine
          spot="coaching_limit"
          disabled={busy}
          onShare={(share) => {
            act('invite');
            invite.closeThen(share);
          }}
        />
      </DialogCard>
    </DialogModal>
  );
}

/**
 * 「+1」 — 서버 지급이 확인된 뒤에만 그려진다(SOMA-1258). 뜰 때 성공 진동을 한 번 주고, 살짝 커졌다(fast) 제자리로 온다(standard).
 * 기기에서 「동작 줄이기」를 켜 두면 움직이지 않고 글자만 보인다.
 */
function RewardPlusOne() {
  const reduceMotion = useReducedMotion();
  const pop = useSharedValue(reduceMotion ? 1 : 0.6);
  useEffect(() => {
    // 미지원 기기·햅틱 모듈 없음은 조용히 넘어간다. then 안에서 불러 동기 오류도 같은 catch 가 받는다.
    void Promise.resolve()
      .then(() => Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success))
      .catch(() => {});
    if (reduceMotion) return;
    pop.value = withSequence(
      withTiming(1.15, { duration: motion.fast, easing: easing.enter }),
      withTiming(1, { duration: motion.standard, easing: easing.standard }),
    );
  }, [reduceMotion, pop]);
  const popStyle = useAnimatedStyle(() => ({ opacity: Math.min(1, pop.value), transform: [{ scale: pop.value }] }));
  return (
    <View style={styles.granted} accessibilityLiveRegion="polite">
      <Animated.Text style={[styles.grantedPlus, popStyle]}>+1</Animated.Text>
      <Text style={styles.grantedText}>{t('pro.rewardGranted')}</Text>
    </View>
  );
}

type RewardFrom = 'coaching_done' | 'talk' | 'upload';

/**
 * hidden: 버튼 없음 · ready: 버튼 · loading: 광고 불러오는 중 · watching: 광고가 화면에 있음 · confirming: 서버 지급 확인 중 ·
 * granted: 지급 확인, 「+1」을 보여 주는 중.
 */
type RewardPhase = 'hidden' | 'ready' | 'loading' | 'watching' | 'confirming' | 'granted';

/**
 * 「광고 보고 1회 더」의 상태(SOMA-1067). 확인창이 열릴 때 서버에 버튼을 보일지 묻고(운영 광고 단위가 없거나 웹이면 묻지 않는다),
 * 누르면 1회용 요청 id 를 실어 보상형 광고를 띄우고, 다 보면 서버 지급을 약 10초까지 묻는다.
 *
 * 확인창에서 부를 때(inDialog)는 watching 동안 확인창을 내리고, 완전히 닫혔다는 알림(onDialogDismissed)을 받은 뒤에 광고를 띄운다.
 * iOS 는 창이 닫히는 중이면 광고를 거절한다(already presenting another view controller, SOMA-1413).
 */
function useRewardedCoaching(open: boolean, onRewarded: (() => void) | undefined, from: RewardFrom, inDialog = false) {
  const { user } = useAuth();
  const userId = user?.id ?? null;
  const unit = Platform.OS === 'web' ? null : rewardedUnitFor(Platform.OS === 'ios' ? 'ios' : 'android', API_URL);
  const wanted = Boolean(onRewarded);
  const [phase, setPhase] = useState<RewardPhase>('hidden');
  const [note, setNote] = useState<string | null>(null);
  const onRewardedRef = useRef(onRewarded);
  useLayoutEffect(() => { onRewardedRef.current = onRewarded; }, [onRewarded]);
  // 화면을 닫았다 다시 열거나 계정이 바뀌면 이전 광고의 응답을 무시한다.
  const eligibleUser = open && wanted && unit ? userId : null;
  const [owner, setOwner] = useState(eligibleUser);
  if (owner !== eligibleUser) {
    setOwner(eligibleUser);
    setNote(null);
    setPhase('hidden');
  }
  const attempt = useRef<symbol | null>(null);
  const hideDialog = useCallback(() => setPhase('watching'), []);
  const { closeThen, onDismissed } = useAfterDialog(hideDialog);
  // 떠나면 닫힘을 기다리던 광고도 여기서 끝낸다 — 확인창이 사라져 닫힘 알림이 오지 않는다.
  useLayoutEffect(() => () => {
    attempt.current = null;
    onDismissed();
  }, [eligibleUser, onDismissed]);

  useEffect(() => {
    if (!eligibleUser) return;
    let alive = true;
    // 옛 서버·꺼진 스위치·대상 아님이면 버튼이 없다. 묻기가 실패해도 확인창은 그대로다.
    Promise.resolve()
      .then(() => api.coachingRewardStatus())
      .then((status) => {
        if (!alive || !status?.available) return;
        setPhase('ready');
        logEvent('coaching_reward_shown', { from });
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [eligibleUser, from]);

  const start = useCallback(async () => {
    if (!unit || !eligibleUser || phase !== 'ready' || attempt.current) return;
    const current = Symbol();
    attempt.current = current;
    const live = () => attempt.current === current;
    try {
      logEvent('coaching_reward_click', { from });
      setNote(null);
      setPhase('loading');
      const requestId = newRequestId();
      const result = await showRewarded(unit, nonPersonalizedAdsOnly(), { userId: eligibleUser, customData: requestId }, undefined, {
        beforeShow: () => {
          // 불러오는 동안 화면을 떠났으면 광고를 띄우지 않는다(거절하면 failed 로 끝난다).
          if (!live()) return Promise.reject(new Error('left'));
          // 완료 화면에는 닫을 창이 없다.
          if (!inDialog) {
            setPhase('watching');
            return Promise.resolve();
          }
          return new Promise<void>((resolve, reject) => {
            closeThen(() => live() ? resolve() : reject(new Error('left')));
          });
        },
        onOpened: () => logEvent('coaching_reward_ad_shown', { from }),
      });
      if (!live()) return;
      if (result !== 'earned') {
        logEvent('coaching_reward_failed', { from, reason: result === 'closed' ? 'closed' : 'no_ad' });
        setNote(t(result === 'closed' ? 'pro.rewardNotFinished' : 'pro.rewardNoAd'));
        setPhase('ready');
        return;
      }
      logEvent('coaching_reward_earned', { from });
      setPhase('confirming');
      const granted = await confirmReward(() => api.coachingRewardGranted(requestId).then((answer) => answer.granted));
      if (!live()) return;
      if (granted) {
        logEvent('coaching_reward_confirmed', { from });
        setPhase('granted');
        await new Promise((resolve) => setTimeout(resolve, REWARD_SHOW_MS));
        if (!live()) return;
        setPhase('hidden');
        onRewardedRef.current?.();
        return;
      }
      logEvent('coaching_reward_failed', { from, reason: 'unconfirmed' });
      setNote(t('pro.rewardUnconfirmed'));
      setPhase('ready');
    } finally {
      if (live()) attempt.current = null;
    }
  }, [unit, eligibleUser, phase, from, inDialog, closeThen]);

  return { phase, note, start, onDialogDismissed: onDismissed };
}

/** 보상 버튼 한 줄 — 확인창과 코칭 완료 화면이 같이 쓴다. 숨김이면 아무것도 그리지 않는다. */
function RewardMore({ reward, onPress }: { reward: ReturnType<typeof useRewardedCoaching>; onPress: () => void }) {
  if (reward.phase === 'hidden') return null;
  if (reward.phase === 'granted') return <RewardPlusOne />;
  const busy = reward.phase === 'loading' || reward.phase === 'confirming';
  return (
    <View style={styles.reward}>
      <Button
        variant="secondary"
        label={t('pro.rewardMore')}
        phLabel="coaching_reward_more"
        loading={busy}
        loadingLabel={reward.phase === 'confirming' ? t('pro.rewardConfirming') : t('pro.rewardLoading')}
        onPress={onPress}
      />
      {reward.note ? <Text style={styles.rewardNote}>{reward.note}</Text> : null}
    </View>
  );
}

/**
 * 코칭 완료 화면의 「광고 보고 1회 더」(SOMA-1297). 서버가 가능하다고 할 때만 보인다. 지급이 확인되면 onRewarded 를 부르며,
 * 회차를 대신 쓰지 않고 일반 코칭 시작 화면으로 보내는 일은 부르는 쪽이 한다.
 */
export function CoachingDoneReward({ onRewarded }: { onRewarded: () => void }) {
  const reward = useRewardedCoaching(true, onRewarded, 'coaching_done');
  return <RewardMore reward={reward} onPress={() => void reward.start()} />;
}

const styles = StyleSheet.create({
  badge: { alignSelf: 'flex-start', height: 28, flexDirection: 'row', alignItems: 'center', gap: space[1], paddingHorizontal: space[3], borderRadius: radius.full, overflow: 'hidden' },
  badgeText: { ...type.micro, color: palette.onAccent },
  reward: { gap: space[2], paddingTop: space[2] },
  rewardNote: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  granted: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[2], paddingTop: space[3] },
  grantedPlus: { ...type.headline, color: palette.blueDeep },
  grantedText: { ...type.body2, color: palette.text },
});
