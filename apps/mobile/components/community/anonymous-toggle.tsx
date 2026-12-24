import { Pressable, StyleSheet, Text, View } from 'react-native';

import { Checkbox } from '@/components/ui/checkbox';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import type { AnonymousPreview } from '@/lib/community';
import { translate as t } from '@/lib/i18n';

/**
 * 글쓰기·댓글 입력 위의 「익명으로 올리기」 줄. 켜면 다른 사람에게 어떻게 보일지 바로 아래 한 줄로 알린다.
 * 기본은 꺼짐(프로필 이름)이다. 문구는 `preview` 가 정하고, 서버가 붙이는 이름과 같은 규칙을 쓴다.
 */
export function AnonymousToggle({
  checked,
  onChange,
  preview,
  phLabel,
  disabled,
}: {
  checked: boolean;
  onChange: (next: boolean) => void;
  preview: AnonymousPreview;
  phLabel: string;
  disabled?: boolean;
}) {
  return (
    <View style={styles.wrap}>
      <Pressable
        style={styles.row}
        onPress={() => onChange(!checked)}
        disabled={disabled}
        accessibilityRole="checkbox"
        accessibilityState={{ checked, disabled: !!disabled }}
        accessibilityLabel={t('community.anonymousLabel')}
        ph-label={phLabel}>
        <Checkbox checked={checked} />
        <Text style={styles.label}>{t('community.anonymousLabel')}</Text>
      </Pressable>
      <Text style={styles.preview}>{previewText(preview)}</Text>
    </View>
  );
}

export function previewText(preview: AnonymousPreview): string {
  if (preview.kind === 'name') return t('community.anonymousPreviewName', { name: preview.name });
  if (preview.kind === 'numbered') return t('community.anonymousPreviewNumbered');
  return t('community.anonymousPreviewReal');
}

const styles = StyleSheet.create({
  wrap: { gap: space[1] },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[2], minHeight: 36 },
  label: { ...type.body2Bold, color: palette.text },
  preview: { ...type.caption, color: palette.textMeta },
});
