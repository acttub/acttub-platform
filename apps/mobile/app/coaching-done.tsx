import Feather from '@expo/vector-icons/Feather';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { Share, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';
import Animated, { FadeInDown, useReducedMotion } from 'react-native-reanimated';

import { AdSlot } from '@/components/ad-slot';
import { CoachingDoneReward } from '@/components/pro-ui';
import { ReportRating } from '@/components/report-rating';
import { TextButton } from '@/components/ui/buttons';
import { DoneScreen } from '@/components/ui/done-screen';
import { easing, motion } from '@/constants/motion';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useAppRating } from '@/hooks/use-app-rating';
import { api } from '@/lib/api';
import { DEFAULT_NOTIFICATION_SETTINGS } from '@/lib/push-policy';
import { translate as t } from '@/lib/i18n';
import { readOptionalPracticeNote } from '@/lib/practice/note';
import type { PracticeNote } from '@/lib/practice/types';
import { currentFirstUseOwner, markFirstUseDone } from '@/lib/practice/first-use-graduation';
import { rememberSessionPracticeDay } from '@/lib/practice-days';

/**
 * 오늘 코칭 끝(pen ⑧ 「오늘 코칭 끝」 TFZ59, SOMA-720) — 배우 일지에서 「저장하기」를 누른 뒤 한 번 보인다.
 *
 * 디자인 시스템 DoneScreen 틀 — 마스코트 · 제목 · 「다음에 해 볼 것」 카드 · 저녁 알림 안내(알림이 켜져 있을 때만) · 평가 · 아래 「홈으로 가기」.
 * 코칭 평가는 배우 일지에서 이 화면으로 옮겼다(pen 메모, 10/19 시안) — 평가는 지금처럼 그 회차의 노트에
 * 남겨(PUT …/note/rating) ops 코칭 노트 평가 집계가 그대로 이어진다. 노트가 없는 회차는 평가 칸을 두지 않는다.
 */
export default function CoachingDoneScreen() {
  const router = useRouter();
  const reduceMotion = useReducedMotion();
  // 코칭을 노트·일지·마무리까지 가 봤으면 첫 사용자 화면은 졸업이다(SOMA-827). 홈 첫 완료 안내는 코칭 뒤 문구다(SOMA-1292).
  useEffect(() => {
    void markFirstUseDone('coach');
  }, []);
  const params = useLocalSearchParams<{ practiceId?: string; startedAt?: string }>();
  const practiceId = params.practiceId?.trim() || null;
  const startedAt = params.startedAt?.trim() || null;
  const [note, setNote] = useState<PracticeNote | null>(null);
  const { after: askRating, element: ratingCard } = useAppRating();
  const [reminderOn, setReminderOn] = useState(DEFAULT_NOTIFICATION_SETTINGS.evening_reminder);

  useEffect(() => {
    if (!practiceId) return;
    let alive = true;
    readOptionalPracticeNote(api.getPracticeNote, practiceId)
      .then((found) => {
        // 노트가 있으면 서버도 이 회차를 연습 1회로 센다 — 시작한 날을 메모리에 적어 홈이 서버를 기다리지 않고 불꽃을 띄우게(SOMA-1075).
        // 그만·영상 아님·생성 실패로 노트가 없거나 시작 시각을 모르면 적지 않는다. 읽기 전에 떠났으면 홈이 서버 기록으로 센다.
        if (!alive) return;
        if (found) {
          rememberSessionPracticeDay(startedAt, currentFirstUseOwner());
          void askRating({ kind: 'coach', practiceId });
        }
        setNote(found);
      })
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, [askRating, practiceId, startedAt]);

  // 저녁 알림 안내는 알림이 켜져 있을 때만 보인다(pen P16.2). 설정을 못 읽으면 기본값(켜짐)을 쓴다.
  useEffect(() => {
    let alive = true;
    Promise.resolve()
      .then(() => api.notificationSettings())
      .then((s) => {
        if (alive) setReminderOn(s.evening_reminder);
      })
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, []);

  // 평가 한 줄 칸을 누르면 키보드 위로 올린다.
  const scrollRef = useRef<ScrollViewInstance | null>(null);
  const liftRatingInput = () => {
    setTimeout(() => scrollRef.current?.scrollToEnd({ animated: true }), 250);
  };

  const share = () => {
    void Share.share({ message: t('journal.shareText') }).catch(() => {});
  };

  const nextTake = note?.next_take?.trim() || null;

  return (
    <>
      <Stack.Screen options={{ headerShown: false, gestureEnabled: false }} />
      <DoneScreen
        scrollRef={scrollRef}
        mascotTop
        title={t(nextTake ? 'note.doneTitle' : 'note.doneTitleNoNext')}
        onHome={() => router.dismissTo('/(tabs)')}
        footer={
          <>
            {/* 광고 칸(SOMA-876) — 연습 중 칸, 아래 버튼 묶음 바로 위. */}
            <AdSlot slot="coaching_done" />
            <TextButton label={t('journal.endShare')} phLabel="coaching_done_share" onPress={share} />
            {/* 무료 3회를 다 쓴 사람에게 서버가 허용할 때만 보인다(SOMA-1297). 지급이 확인되면 일반 코칭 시작 화면으로 간다. */}
            <CoachingDoneReward onRewarded={() => router.replace('/upload')} />
          </>
        }>
        <View style={styles.content}>
          {nextTake && (
            // 노트는 화면이 뜬 뒤에 도착한다 — 툭 끼어들지 않게 살짝 올라오며 나타난다(1.2.0 QA).
            <Animated.View style={styles.nextCard} entering={reduceMotion ? undefined : FadeInDown.duration(motion.standard).easing(easing.enter)}>
              <Text style={styles.nextLabel}>{t('note.doneNextLabel')}</Text>
              <Text style={styles.nextText}>{nextTake}</Text>
            </Animated.View>
          )}
          {reminderOn && (
            <View style={styles.reminder}>
              <Feather name="bell" size={16} color={palette.iconFaint} />
              <Text style={styles.reminderText}>{t('note.doneReminder')}</Text>
            </View>
          )}
          {practiceId && note && <ReportRating practiceId={practiceId} initial={note.my_rating} key={note.id} onInputFocus={liftRatingInput} />}
          {ratingCard}
        </View>
      </DoneScreen>
    </>
  );
}

const styles = StyleSheet.create({
  content: { gap: space[4], paddingTop: space[3] },
  nextCard: { gap: space[2], padding: space[4], borderRadius: radius.lg, borderWidth: 1, borderColor: palette.border, backgroundColor: palette.bg },
  nextLabel: { ...type.captionBold, color: palette.blueDeep },
  nextText: { ...type.headline, color: palette.text },
  reminder: { flexDirection: 'row', alignItems: 'center', gap: space[2], padding: space[3], borderRadius: radius.md, backgroundColor: palette.bgSubtle },
  reminderText: { flex: 1, ...type.caption, color: palette.textSub },
});
