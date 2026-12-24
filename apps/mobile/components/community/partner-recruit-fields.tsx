import { StyleSheet, Text, View } from 'react-native';

import { Chip } from '@/components/ui/chip';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { PRACTICE_MODES, RECRUIT_FIELD_MAX, practiceModeLabel, type PracticeMode } from '@/lib/community';
import { translate as t } from '@/lib/i18n';

/**
 * 연습 파트너 모집 칸(SOMA-1309) — 필요한 역할·가능한 시간대·연습 방식(온라인·대면·상관없음) 셋과, 게시하면 문의한 사람에게
 * 보이는 프로필 범위(공개 이름·프로필 사진) 안내. 글쓰기 화면이 「상대역 모집」을 켰을 때만 그린다.
 * 연락처는 칸에 쓸 수 없고(422 community_contact_info) 연락은 앱 안 메시지로 온다.
 */
export function PartnerRecruitFields({
  roles,
  timeSlots,
  mode,
  contactError,
  onRoles,
  onTimeSlots,
  onMode,
}: {
  roles: string;
  timeSlots: string;
  mode: PracticeMode | null;
  contactError: boolean;
  onRoles: (value: string) => void;
  onTimeSlots: (value: string) => void;
  onMode: (value: PracticeMode) => void;
}) {
  return (
    <View style={styles.wrap}>
      <Text style={styles.label}>{t('communityNew.recruitRolesLabel')}</Text>
      <TextField
        value={roles}
        onChangeText={onRoles}
        placeholder={t('communityNew.recruitRolesPh')}
        accessibilityLabel={t('communityNew.recruitRolesLabel')}
        maxLength={RECRUIT_FIELD_MAX}
        error={contactError ? t('communityNew.contactError') : null}
      />
      <Text style={[styles.label, styles.gapTop]}>{t('communityNew.recruitTimeLabel')}</Text>
      <TextField
        value={timeSlots}
        onChangeText={onTimeSlots}
        placeholder={t('communityNew.recruitTimePh')}
        accessibilityLabel={t('communityNew.recruitTimeLabel')}
        maxLength={RECRUIT_FIELD_MAX}
      />
      <Text style={[styles.label, styles.gapTop]}>{t('communityNew.recruitModeLabel')}</Text>
      <View style={styles.chips}>
        {PRACTICE_MODES.map((value) => (
          <Chip
            key={value}
            label={practiceModeLabel(value)}
            role="radio"
            selected={mode === value}
            phLabel={`community_recruit_mode_${value}`}
            onPress={() => onMode(value)}
          />
        ))}
      </View>
      <Text style={styles.notice}>{t('communityNew.recruitProfileNotice')}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: { gap: space[2] },
  label: { ...type.body2Bold, color: palette.text },
  gapTop: { marginTop: space[1] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  notice: { ...type.caption, color: palette.textMeta },
});
