import { StyleSheet } from 'react-native';

import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';

/** 입시 목록·상세와 오디션의 공고 카드와 분류 표식. */
export const boardStyles = StyleSheet.create({
  card: { backgroundColor: palette.bg, borderRadius: radius.lg, borderWidth: 1, borderColor: palette.border },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[1.5], flexWrap: 'wrap' },
  tag: {
    paddingHorizontal: space[1.5],
    ...type.micro,
    height: 20,
    lineHeight: 20,
    borderRadius: radius.full,
    overflow: 'hidden',
    backgroundColor: palette.bgSoft,
    color: palette.textSub,
  },
});

/** 배지 tone → 색. 오늘 마감은 danger-soft, 다가오는 일정은 blue-soft, 그 밖은 bg-soft. */
export const BADGE_TONE = {
  today: StyleSheet.create({ box: { backgroundColor: palette.dangerSoft }, text: { color: palette.danger } }),
  live: StyleSheet.create({ box: { backgroundColor: palette.blueSoft }, text: { color: palette.blueDeep } }),
  muted: StyleSheet.create({ box: { backgroundColor: palette.bgSoft }, text: { color: palette.textSub } }),
};

/** 홈 입시와 오디션은 마감 3일 전부터 빨강, 그 밖은 파랑이다. */
export function ddayTone(days: number) {
  return days <= 3 ? BADGE_TONE.today : BADGE_TONE.live;
}
