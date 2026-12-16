import { Pressable, StyleSheet, Text, View } from 'react-native';

import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

export type CommunitySection = 'board' | 'auditions' | 'admissions';

const SECTIONS: { key: CommunitySection; label: string }[] = [
  { key: 'board', label: 'community.tabBoard' },
  { key: 'auditions', label: 'community.tabAuditions' },
  { key: 'admissions', label: 'community.tabAdmissions' },
];

/** 주소의 `section` 값이 큰 분류 이름인가 — `/community?section=<분류>` 로 분류를 골라 여는 길(홈 「게시판 더 보기」, 옛 `/auditions` 넘기기). */
export function isCommunitySection(value: unknown): value is CommunitySection {
  return SECTIONS.some((s) => s.key === value);
}

/**
 * 커뮤니티 탭 머리 아래 큰 분류(SOMA-1268, Figma 「안 A — 큰 분류 탭」) — 게시판 · 오디션 · 입시.
 * 글자 title1, 고른 분류는 `text`, 나머지는 `text-disabled`. 분류는 글자 폭만큼, 사이 20, 왼쪽 정렬. 밑줄은 없다.
 * 세부 칩(게시판 칸·오디션 분야·입시 필터)은 고른 분류의 목록이 그 아래에 그린다.
 */
export function CommunitySectionTabs({
  value,
  onChange,
}: {
  value: CommunitySection;
  onChange: (next: CommunitySection) => void;
}) {
  return (
    <View style={styles.row} accessibilityRole="tablist">
      {SECTIONS.map(({ key, label }) => {
        const on = value === key;
        return (
          <Pressable
            key={key}
            onPress={() => onChange(key)}
            accessibilityRole="tab"
            accessibilityState={{ selected: on }}
            ph-label={`community_section_${key}`}>
            <Text style={[styles.label, on && styles.labelOn]}>{t(label)}</Text>
          </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', gap: space[5], paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[1] },
  label: { ...type.title1, color: palette.textDisabled },
  labelOn: { color: palette.text },
});
