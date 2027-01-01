import Feather from '@expo/vector-icons/Feather';
import { useCallback, useState, type ReactNode } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { Checkbox } from '@/components/ui/checkbox';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import type { ConsentDocument } from '@/lib/api';
import { canSubmitConsentDecisions, type ConsentChoice } from '@/lib/consent-entry-submission';
import { translate as t } from '@/lib/i18n';
import { entryMarketingDecisions, marketingDecisionNotice, shouldNoticeEntryDecisions } from '@/lib/marketing-consent';
import { showMarketingNotice } from '@/lib/marketing-notice';

/** 가입은 한 줄에 여러 문서, 재동의는 한 줄에 한 문서다. 체크를 풀면 결정을 빼고 보낼 때만 거절로 채운다. */
export function useConsentChoices(documents: readonly ConsentDocument[]) {
  const [choices, setChoices] = useState(() => new Map<string, ConsentChoice>());
  const [busy, setBusy] = useState(false);
  const reset = useCallback(() => setChoices(new Map()), []);

  const choose = (items: readonly ConsentDocument[], granted?: boolean) => {
    setChoices((current) => {
      const next = new Map(current);
      for (const { id } of items) {
        if (granted ?? (current.get(id) !== 'granted')) next.set(id, 'granted');
        else next.delete(id);
      }
      return next;
    });
  };

  // 광고성 정보 수신 동의 결과(정보통신망법 제50조 제7항)는 가입 성공·재동의 확인 뒤에만 알린다.
  // 두 화면이 바로 내려가므로 다음 화면 위의 공통 안내(S5.13)로 보낸다.
  const notifyMarketing = () => {
    const decisions = entryMarketingDecisions(documents, choices);
    if (!shouldNoticeEntryDecisions(decisions)) return;
    const notice = marketingDecisionNotice(decisions, new Date());
    if (notice) showMarketingNotice(notice);
  };

  const canProceed = canSubmitConsentDecisions(documents, choices);
  return { choices, canProceed, choose, reset, busy, setBusy, notifyMarketing };
}

/**
 * 필수·선택 모두 체크 한 줄이다. 선택 문서는 체크하면 동의, 비워 두면 거절이다(SOMA-544).
 * 거절 버튼을 두면 안 고르고 지나갈 수가 없어 '선택'이라는 말과 어긋났다.
 * children은 줄 아래에 펼쳐 보일 것(가입 화면의 문서 본문)이다.
 */
export function ConsentRow({
  label,
  checked,
  locked,
  onToggle,
  onOpen,
  expanded,
  children,
  inPopup,
  tag,
}: {
  label: string;
  checked: boolean;
  locked: boolean;
  onToggle: () => void;
  onOpen?: () => void;
  expanded?: boolean;
  children?: ReactNode;
  inPopup?: boolean;
  /** 필수/선택 꼬리표. 접근성 이름은 「필수 제목」이다. */
  tag?: { text: string; required: boolean };
}) {
  return (
    <View>
      <Pressable
        style={[styles.row, inPopup && styles.popupRow, locked && styles.locked]}
        onPress={onToggle}
        disabled={locked}
        accessibilityRole="checkbox"
        accessibilityLabel={tag ? `${tag.text} ${label}` : undefined}
        accessibilityState={{ checked, disabled: locked }}>
        <Checkbox checked={checked} />
        {tag && (
          <View style={[styles.tag, tag.required ? styles.tagRequired : styles.tagOptional]}>
            <Text style={[styles.tagText, tag.required ? styles.tagTextRequired : styles.tagTextOptional]}>{tag.text}</Text>
          </View>
        )}
        <Text style={[styles.label, inPopup && styles.popupLabel]} numberOfLines={2}>
          {label}
        </Text>
        {onOpen && (
          <Pressable
            hitSlop={10}
            onPress={onOpen}
            accessibilityRole="button"
            accessibilityLabel={t(expanded ? 'common.fold' : 'common.view')}
            ph-label="consent_row_open">
            <Feather name={expanded ? 'chevron-down' : 'chevron-right'} size={inPopup ? 18 : 20} color={palette.iconFaint} />
          </Pressable>
        )}
      </Pressable>
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  row: { minHeight: 56, flexDirection: 'row', alignItems: 'flex-start', gap: space[3], paddingVertical: space[4] },
  popupRow: { minHeight: 52, paddingVertical: 15 },
  locked: { opacity: 0.6 },
  tag: { height: 20, marginTop: 2, paddingHorizontal: space[1.5], borderRadius: radius.full, alignItems: 'center', justifyContent: 'center' },
  tagRequired: { backgroundColor: palette.blueSoft },
  tagOptional: { backgroundColor: palette.bgSoft },
  tagText: type.micro,
  tagTextRequired: { color: palette.blueDeep },
  tagTextOptional: { color: palette.textMeta },
  label: { flex: 1, ...type.body1Bold, color: palette.text },
  popupLabel: type.body2Bold,
});
