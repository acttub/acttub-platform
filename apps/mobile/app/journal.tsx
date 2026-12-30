import Feather from '@expo/vector-icons/Feather';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { StatusScreen } from '@/components/ui/status-screen';
import { TextField } from '@/components/ui/text-field';
import { KeyboardLift } from '@/components/keyboard-lift';
import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { api } from '@/lib/api';
import { aheadApi } from '@/lib/screen-api';
import { translate as t } from '@/lib/i18n';
import {
  buildUpdate,
  editOf,
  journalMeta,
  journalSummary,
  journalTitle,
  type JournalEdit,
  type JournalRow,
  type PracticeJournal,
} from '@/lib/practice/journal';
import { SkeletonDetail } from '@/components/ui/skeleton';

/**
 * 배우 일지(practice.journal, SOMA-720) — 예전에 만든 일지를 보고 고친다. 연습 기록에서 일지가 있는 회차를 열면 온다(report-detail).
 *
 * pen ⑧ 「배우 일지(노트) · 완성 (요약형)」(On3qF, 목적별 ZQOn3·s6jZZY) → 오른쪽 위 「편집」(s8Reko).
 */
export default function JournalScreen() {
  const router = useRouter();
  const { practiceId } = useLocalSearchParams<{ practiceId: string }>();
  const [journal, setJournal] = useState<PracticeJournal | null>(null);
  const [loadFailed, setLoadFailed] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [edit, setEdit] = useState<JournalEdit | null>(null);
  const [saving, setSaving] = useState(false);
  const [open, setOpen] = useState<Record<string, boolean>>({});
  const mounted = useRef(true);

  const load = useCallback(async () => {
    setLoadFailed(false);
    try {
      const found = await aheadApi.getPracticeJournal(practiceId);
      if (mounted.current) setJournal(found);
    } catch {
      if (mounted.current) setLoadFailed(true);
    }
  }, [practiceId]);

  useEffect(() => {
    mounted.current = true;
    void load();
    return () => {
      mounted.current = false;
    };
  }, [load]);

  /** 고친 것을 저장한다. 성공하면 편집을 닫는다. */
  const saveEdit = async () => {
    if (!journal || !edit) return;
    setSaving(true);
    setError(null);
    try {
      const saved = await api.updatePracticeJournal(practiceId, buildUpdate(journal, edit));
      if (!mounted.current) return;
      setJournal(saved);
      setEdit(null);
    } catch {
      if (mounted.current) setError(t('journal.saveFail'));
    } finally {
      if (mounted.current) setSaving(false);
    }
  };

  const headerRight = journal ? (
    <TextButton
      label={edit ? t('journal.done') : t('journal.edit')}
      tone="accent"
      size="large"
      phLabel={edit ? 'journal_edit_done' : 'journal_edit'}
      disabled={saving}
      onPress={() => (edit ? void saveEdit() : setEdit(editOf(journal)))}
    />
  ) : null;

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader
        title={t('journal.title')}
        left={<NavBackButton onPress={() => (edit ? setEdit(null) : router.back())} phLabel="journal_back" />}
        right={headerRight}
      />

      {loadFailed && (
        <StatusScreen title={t('journal.loadFail')} body={t('journal.loadFailBody')} primary={{ label: t('common.retry'), onPress: () => void load() }} />
      )}
      {!journal && !loadFailed && <SkeletonDetail lines={5} />}

      {journal && (
        <KeyboardLift aboveSafeBottom>
          <JournalBody journal={journal} edit={edit} onEdit={setEdit} open={open} onToggle={(key) => setOpen((was) => ({ ...was, [key]: !was[key] }))} />
          {error && (
            <View style={styles.footerError}>
              <InlineErrorLine message={error} />
            </View>
          )}
          {edit && (
            <CtaBar safeBottom={false}>
              <PrimaryButton label={t('journal.save')} loading={saving} disabled={saving} onPress={() => void saveEdit()} />
            </CtaBar>
          )}
        </KeyboardLift>
      )}
    </SafeAreaView>
  );
}

/** 요약형 완성 일지(On3qF)와 편집(s8Reko). 편집 중엔 후기·다음에 해 볼 것·모든 줄이 입력 칸이 된다. */
function JournalBody({
  journal,
  edit,
  onEdit,
  open,
  onToggle,
}: {
  journal: PracticeJournal;
  edit: JournalEdit | null;
  onEdit: (edit: JournalEdit) => void;
  open: Record<string, boolean>;
  onToggle: (key: string) => void;
}) {
  const summary = journalSummary(journal);
  const notice =
    journal.draft_status === 'failed' ? t('journal.draftFailed') : journal.draft_status === 'pending' ? t('journal.draftPending') : null;
  const showTop = !!edit || !!summary.review || !!summary.feelingTag || summary.unknownCount > 0;

  return (
    <KeyboardAwareScroll contentContainerStyle={styles.body}>
      <Text style={styles.meta}>{journalMeta(journal)}</Text>
      <Text style={styles.title} accessibilityRole="header">
        {journalTitle(journal)}
      </Text>

      {showTop && (
        <View style={styles.reviewBox} testID="journal-review">
          {edit ? (
            <TextField
              style={styles.editArea}
              value={edit.review}
              onChangeText={(review) => onEdit({ ...edit, review })}
              multiline
              maxLength={300}
              placeholder={t('journal.q4Ph')}
              accessibilityLabel={t('journal.q4')}
            />
          ) : summary.review ? (
            <Text style={styles.review}>{`“${summary.review}”`}</Text>
          ) : null}
          {(summary.feelingTag || summary.unknownCount > 0) && (
            <View style={styles.tags}>
              {summary.feelingTag && (
                <View style={styles.tag}>
                  <Text style={styles.tagText}>{summary.feelingTag}</Text>
                </View>
              )}
              {summary.unknownCount > 0 && (
                <View style={styles.tag}>
                  <Text style={[styles.tagText, styles.tagAccent]}>{t('journal.unknownCount', { count: summary.unknownCount })}</Text>
                </View>
              )}
            </View>
          )}
          {edit && <Text style={styles.editHint}>{t('journal.editHint')}</Text>}
        </View>
      )}

      {(edit || summary.next) && (
        <View style={styles.nextBlock}>
          <Text style={styles.nextLabel}>{t('journal.nextLabel')}</Text>
          {edit ? (
            <TextField
              style={styles.editArea}
              value={edit.next}
              onChangeText={(next) => onEdit({ ...edit, next })}
              multiline
              maxLength={300}
              placeholder={t('journal.q3Ph')}
              accessibilityLabel={t('journal.nextLabel')}
            />
          ) : (
            <Text style={styles.next}>{summary.next}</Text>
          )}
        </View>
      )}

      {notice && <Text style={styles.notice}>{notice}</Text>}

      <View style={styles.list}>
        {summary.rows.map((row, index) =>
          edit ? (
            <EditRow key={row.key} row={row} edit={edit} onEdit={onEdit} last={index === summary.rows.length - 1} />
          ) : (
            <Pressable
              key={row.key}
              style={[styles.row, index === summary.rows.length - 1 && styles.rowLast]}
              onPress={() => onToggle(row.key)}
              accessibilityRole="button"
              accessibilityState={{ expanded: !!open[row.key] }}
              ph-label={`journal_row_${row.key}`}>
              <View style={styles.rowHead}>
                <View style={styles.flex}>
                  <Text style={styles.rowLabel}>{row.label}</Text>
                  {!open[row.key] && (
                    <Text style={styles.rowPreview} numberOfLines={1}>
                      {row.preview}
                    </Text>
                  )}
                </View>
                <Feather name={open[row.key] ? 'chevron-down' : 'chevron-right'} size={18} color={palette.iconFaint} />
              </View>
              {open[row.key] &&
                row.lines.map((line) => (
                  <Text key={line.id} style={styles.rowLine}>
                    {line.prefix ? `${line.prefix} · ` : ''}
                    {line.text}
                  </Text>
                ))}
            </Pressable>
          ),
        )}
      </View>
    </KeyboardAwareScroll>
  );
}

/** 편집 중 목록 한 줄 — 줄마다 입력 칸(연필). 해 보니의 고른 칩은 그대로 두고 글만 고친다. */
function EditRow({ row, edit, onEdit, last }: { row: JournalRow; edit: JournalEdit; onEdit: (edit: JournalEdit) => void; last: boolean }) {
  const field = (index: number): { value: string; set: (text: string) => void } => {
    switch (row.key) {
      case 'feeling':
        return { value: edit.feelingText, set: (text) => onEdit({ ...edit, feelingText: text }) };
      case 'unknown':
        return { value: edit.unknown, set: (text) => onEdit({ ...edit, unknown: text }) };
      default: {
        const key = row.key;
        return {
          value: edit[key][index] ?? '',
          set: (text) => onEdit({ ...edit, [key]: edit[key].map((was, i) => (i === index ? text : was)) }),
        };
      }
    }
  };
  // 화면 줄과 편집 값의 자리를 맞춘다 — AI 칸은 원래 순서의 몇 번째인지로 고친다.
  const indexes = row.lines.map((line) => Number(line.id.split('-')[1] ?? 0));
  // 서버가 받는 길이 — 배우의 답은 300자, 자동 칸은 줄마다 200자.
  const maxLength = row.key === 'feeling' || row.key === 'unknown' ? 300 : 200;
  return (
    <View style={[styles.row, last && styles.rowLast]}>
      <Text style={styles.rowLabel}>{row.label}</Text>
      {row.lines.map((line, i) => {
        const { value, set } = field(indexes[i]);
        return (
          <View key={line.id} style={styles.editField}>
            {line.prefix && row.key !== 'feeling' ? <Text style={styles.editPrefix}>{line.prefix}</Text> : null}
            <TextField style={styles.editArea} value={value} onChangeText={set} multiline maxLength={maxLength} accessibilityLabel={row.label} />
          </View>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1, gap: space[1] },
  footerError: { paddingHorizontal: space.gutter, paddingBottom: space[2] },
  body: { paddingTop: space[3], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[4] },

  meta: { ...type.captionBold, color: palette.textMeta },
  title: { ...type.title2, color: palette.text },
  reviewBox: { gap: space[3], backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4] },
  review: { ...type.headline, color: palette.text },
  tags: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  tag: { backgroundColor: palette.bg, borderRadius: radius.full, paddingVertical: space[1.5], paddingHorizontal: space[3] },
  tagText: { ...type.captionBold, color: palette.textSub },
  tagAccent: { color: palette.blueDeep },
  editHint: { ...type.caption, color: palette.blueDeep },
  nextBlock: { gap: space[1.5] },
  nextLabel: { ...type.captionBold, color: palette.blueDeep },
  next: { ...type.body1Bold, color: palette.text },
  notice: { ...type.captionBold, color: palette.amber },
  list: { gap: 0 },
  row: { gap: space[2], paddingVertical: space[3], borderBottomWidth: 1, borderBottomColor: palette.border },
  rowLast: { borderBottomWidth: 0 },
  rowHead: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  rowLabel: { ...type.body2Bold, color: palette.text },
  rowPreview: { ...type.caption, color: palette.textMeta },
  rowLine: { ...type.body2, color: palette.textSub },
  editField: { gap: space[1] },
  editArea: { paddingVertical: space[3], textAlignVertical: 'top' },
  editPrefix: { ...type.captionBold, color: palette.blueDeep },
});
