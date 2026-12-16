import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import * as Haptics from 'expo-haptics';
import { useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Platform, StyleSheet, Text, View } from 'react-native';
import Animated, { useAnimatedStyle, useReducedMotion, useSharedValue, withSequence, withTiming } from 'react-native-reanimated';

import { PRO_STOPS } from '@/components/home-plan-badge';
import { BandGradient } from '@/components/ui/band-gradient';
import { Button } from '@/components/ui/buttons';
import { DialogButtons, DialogCard, DialogModal } from '@/components/ui/dialog';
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
/** 확인창이 사라지는 시간(Modal fade). 다 사라진 뒤에 광고를 띄운다 — iOS 는 떠 있는 Modal 위에 광고 화면을 올리지 못한다. */
const DIALOG_FADE_MS = 350;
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
  from: string;
  onRewarded?: () => void;
}) {
  const router = useRouter();
  const reward = useRewardedCoaching(visible, onRewarded);
  const busy = reward.phase === 'loading' || reward.phase === 'confirming' || reward.phase === 'granted';
  const acted = useRef(false);
  useEffect(() => {
    if (!visible) return;
    acted.current = false;
    logEvent('free_limit_shown', { kind: 'coaching', from });
  }, [visible, from]);
  const act = (action: 'pro' | 'later' | 'close' | 'reward') => {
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
    <DialogModal visible={visible && reward.phase !== 'watching'} onRequestClose={dismiss} onBackdropPress={busy ? undefined : dismiss}>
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
        {reward.phase === 'granted' ? (
          <RewardPlusOne />
        ) : reward.phase !== 'hidden' ? (
          <View style={styles.reward}>
            <Button
              variant="secondary"
              label={t('pro.rewardMore')}
              phLabel="coaching_reward_more"
              loading={busy}
              loadingLabel={reward.phase === 'confirming' ? t('pro.rewardConfirming') : t('pro.rewardLoading')}
              onPress={() => {
                act('reward');
                void reward.start();
              }}
            />
            {reward.note ? <Text style={styles.rewardNote}>{reward.note}</Text> : null}
          </View>
        ) : null}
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

/**
 * hidden: 버튼 없음 · ready: 버튼 · loading: 광고 불러오는 중 · watching: 광고가 화면에 있음 · confirming: 서버 지급 확인 중 ·
 * granted: 지급 확인, 「+1」을 보여 주는 중.
 */
type RewardPhase = 'hidden' | 'ready' | 'loading' | 'watching' | 'confirming' | 'granted';

/**
 * 「광고 보고 1회 더」의 상태(SOMA-1067). 확인창이 열릴 때 서버에 버튼을 보일지 묻고(운영 광고 단위가 없거나 웹이면 묻지 않는다),
 * 누르면 1회용 요청 id 를 실어 보상형 광고를 띄우고, 다 보면 서버 지급을 약 10초까지 묻는다.
 */
function useRewardedCoaching(open: boolean, onRewarded?: () => void) {
  const { user } = useAuth();
  const userId = user?.id ?? null;
  const unit = Platform.OS === 'web' ? null : rewardedUnitFor(Platform.OS === 'ios' ? 'ios' : 'android', API_URL);
  const wanted = Boolean(onRewarded);
  const [phase, setPhase] = useState<RewardPhase>('hidden');
  const [note, setNote] = useState<string | null>(null);
  const openRef = useRef(open);
  openRef.current = open;
  const onRewardedRef = useRef(onRewarded);
  onRewardedRef.current = onRewarded;

  useEffect(() => {
    setNote(null);
    setPhase('hidden');
    if (!open || !wanted || !unit || !userId) return;
    let alive = true;
    // 옛 서버·꺼진 스위치·대상 아님이면 버튼이 없다. 묻기가 실패해도 확인창은 그대로다.
    Promise.resolve()
      .then(() => api.coachingRewardStatus())
      .then((status) => {
        if (!alive || !status?.available) return;
        setPhase('ready');
        logEvent('coaching_reward_shown');
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
  }, [open, wanted, unit, userId]);

  const start = useCallback(async () => {
    if (!unit || !userId || phase !== 'ready') return;
    logEvent('coaching_reward_click');
    setNote(null);
    setPhase('loading');
    const requestId = newRequestId();
    const result = await showRewarded(unit, nonPersonalizedAdsOnly(), { userId, customData: requestId }, undefined, {
      beforeShow: () => {
        setPhase('watching');
        return new Promise((resolve) => setTimeout(resolve, DIALOG_FADE_MS));
      },
      onOpened: () => logEvent('coaching_reward_ad_shown'),
    });
    if (!openRef.current) return;
    if (result !== 'earned') {
      logEvent('coaching_reward_failed', { reason: result === 'closed' ? 'closed' : 'no_ad' });
      setNote(t(result === 'closed' ? 'pro.rewardNotFinished' : 'pro.rewardNoAd'));
      setPhase('ready');
      return;
    }
    setPhase('confirming');
    const granted = await confirmReward(() => api.coachingRewardGranted(requestId).then((answer) => answer.granted));
    if (!openRef.current) return;
    if (granted) {
      logEvent('coaching_reward_confirmed');
      setPhase('granted');
      await new Promise((resolve) => setTimeout(resolve, REWARD_SHOW_MS));
      if (!openRef.current) return;
      setPhase('hidden');
      onRewardedRef.current?.();
      return;
    }
    logEvent('coaching_reward_failed', { reason: 'unconfirmed' });
    setNote(t('pro.rewardUnconfirmed'));
    setPhase('ready');
  }, [unit, userId, phase]);

  return { phase, note, start };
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
