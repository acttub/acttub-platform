import Feather from '@expo/vector-icons/Feather';
import Ionicons from '@expo/vector-icons/Ionicons';
import { StyleSheet, Text, View } from 'react-native';

import { SkeletonBlock } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

export type WeekDay = { key: string; label: string; isToday: boolean; count: number };

/**
 * 「이번 주 연습」 카드(홈 히어로 아래). 오늘이 맨 오른쪽인 최근 7일 원과 연속·누적 알약.
 * 연습한 날은 파란 원에 체크, 오늘 아직 안 했으면 파란 테두리 원이다.
 * 12/9 사용자 요청으로 1.1.x 모양(🔥 N일째! · 누적 M일 + 체크 원)으로 되돌렸다(원 차오름 안은 쓰지 않는다).
 * `loading`이면 원 자리만 회색 뼈대로 둔다.
 */
export function WeekPracticeCard({
  days,
  streak,
  totalDays,
  loading,
}: {
  days: readonly WeekDay[];
  streak: number;
  totalDays: number;
  loading: boolean;
}) {
  return (
    <View style={styles.card} testID="home-week">
      <View style={styles.head}>
        <Text style={styles.title} accessibilityRole="header">{t('home.weekTitle')}</Text>
        {/* 연속이 있으면 「🔥 3일째! · 누적 12일」, 끊겼으면 「누적 12일」만 — 연속이 0 이어도 쌓인 날은 보인다(SOMA-1003). */}
        {!loading && totalDays > 0 && (
          <View
            style={styles.pill}
            testID="home-streak"
            accessible
            accessibilityLabel={
              streak > 0
                ? `${t('home.streakA11y', { n: streak })}, ${t('home.totalDaysA11y', { n: totalDays })}`
                : t('home.totalDaysA11y', { n: totalDays })
            }>
            {streak > 0 && <Ionicons name="flame-outline" size={16} color={palette.flame} />}
            <Text style={styles.pillText}>
              {streak > 0
                ? `${t('home.streakDaysRow', { n: streak })} · ${t('home.totalDays', { n: totalDays })}`
                : t('home.totalDays', { n: totalDays })}
            </Text>
          </View>
        )}
      </View>
      <View style={styles.week}>
        {days.map((d) => {
          const dayName = d.isToday ? t('home.today') : d.label;
          return (
            <View key={d.key} style={styles.col}>
              {loading ? (
                <SkeletonBlock width={36} height={36} radius={radius.full} />
              ) : (
                <View
                  testID={d.count > 0 ? 'home-week-done' : d.isToday ? 'home-week-today' : 'home-week-empty'}
                  accessible
                  accessibilityLabel={d.count > 0 ? t('home.weekDayA11y', { day: dayName, n: d.count }) : t('home.weekDayEmptyA11y', { day: dayName })}
                  style={[styles.dot, d.count > 0 && styles.dotDone, d.count === 0 && d.isToday && styles.dotToday]}>
                  {d.count > 0 && <Feather name="check" size={18} color={palette.onAccent} />}
                </View>
              )}
              <Text style={[styles.label, d.isToday && styles.labelToday]}>{dayName}</Text>
            </View>
          );
        })}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: palette.bg,
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    padding: space[4],
    gap: space[3],
  },
  head: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  title: { ...type.headline, color: palette.text },
  pill: { flexDirection: 'row', alignItems: 'center', gap: space[1] },
  pillText: { ...type.captionBold, color: palette.text },
  week: { flexDirection: 'row', justifyContent: 'space-between' },
  col: { alignItems: 'center', gap: space[1.5], width: 40 },
  dot: { width: 36, height: 36, borderRadius: radius.full, backgroundColor: palette.bgSoft, alignItems: 'center', justifyContent: 'center' },
  dotDone: { backgroundColor: palette.blue },
  dotToday: { backgroundColor: palette.bg, borderWidth: 1.5, borderColor: palette.blue },
  label: { ...type.micro, color: palette.textMeta },
  labelToday: { color: palette.text },
});
