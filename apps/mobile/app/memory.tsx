import { useRouter } from 'expo-router';
import { useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { Button } from '@/components/ui/buttons';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { TextField } from '@/components/ui/text-field';
import { Screen } from '@/components/ui/screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { api, type MemoryField } from '@/lib/api';
import { translate } from '@/lib/i18n';
import { MEMORY_VALUE_MAX, memoryFields, memoryValueTooLong } from '@/lib/practice/memory';
import { runTask } from '@/lib/run-task';

/**
 * 코치가 나에 대해 기억하는 것 — 배우가 보고 고치는 화면.
 *
 * 코치는 연습이 끝날 때마다 대화에서 알아낸 것을 여기에 쌓고, 다음 연습을 시작할 때
 * 이걸 읽는다. 그래서 **틀린 내용을 되돌릴 수 있는 유일한 자리**가 이 화면이다.
 * 없으면 잘못 적힌 기억이 이후 모든 대화의 전제로 남는다.
 *
 * 두 가지를 반드시 보여준다.
 * - **어느 연습에서 나온 말인지** — 근거를 봐야 고칠지 판단이 선다.
 * - **누가 적었는지** — 내가 고친 칸은 코치가 다시 덮지 않는다는 걸 알아야
 *   고치는 의미가 생긴다.
 *
 * 성별·나이는 0.1.0에서 프로필로 옮겼다(practice.memory) — 코치는 그것을 추론하지 않는다. 값은 1,000자까지다.
 */

export default function MemoryScreen() {
  const router = useRouter();
  const { confirm, alert, dialog } = useAppDialog();
  const { data: items, error, reload, setData } = useLoad('memory', async () => {
    const { items } = await api.actorMemory();
    return Object.fromEntries(items.map((item) => [item.field, item]));
  });
  // 고친 칸만 따로 둔다. 저장할 때 앞뒤 공백을 잘라도 입력 중인 글은 바꾸지 않는다.
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState<string | null>(null);
  const [savedField, setSavedField] = useState<string | null>(null);
  const filled = Object.keys(items ?? {});
  const hasAny = filled.length > 0;

  const failed = (title: string) => (error: unknown) =>
    void alert({ title: translate(title), message: error instanceof Error ? error.message : translate('common.tryLater') });

  const save = (field: MemoryField, draft: string) => {
    const value = draft.trim();
    if (!value) return;
    if (memoryValueTooLong(value)) {
      void alert({ title: translate('memory.saveFailTitle'), message: translate('memory.tooLong') });
      return;
    }
    setSaving(field);
    void runTask(
      async () => {
        const saved = await api.saveActorMemory(field, value);
        setData((prev) => ({ ...prev, [field]: saved }));
        setSavedField(field);
        setTimeout(() => setSavedField(null), 1500);
      },
      failed('memory.saveFailTitle'),
      () => setSaving(null),
    );
  };

  const remove = async (field?: MemoryField) => {
    const ok = await confirm({
      title: field
        ? translate('memory.deleteOneTitle', { label: translate(`memory.fields.${field}.label`) })
        : translate('memory.deleteAllTitle'),
      message: translate(field ? 'memory.deleteOneMsg' : 'memory.deleteAllMsg'),
      confirmLabel: translate(field ? 'memory.deleteOneConfirm' : 'memory.deleteAllConfirm'),
      destructive: true,
    });
    if (!ok) return;
    await runTask(async () => {
      if (field) {
        await api.deleteActorMemory(field);
        setData((prev) => {
          const next = { ...prev };
          delete next[field];
          return next;
        });
        setDrafts((prev) => ({ ...prev, [field]: '' }));
      } else {
        await api.deleteAllActorMemory();
        setData(() => ({}));
        setDrafts({});
      }
    }, failed('memory.deleteFailTitle'));
  };

  const intro = (
    <Text style={styles.screenHint}>
      {translate('memory.introBody')}
      {'\n'}
      {translate('memory.introFix')}
      <Text style={styles.bold}>{translate('memory.introBold')}</Text>
    </Text>
  );

  return (
    <Screen title={translate('memory.screenTitle')} edges={['top']}>
      {error ? (
        <StatusScreen
          title={translate('memory.loadFailTitle')}
          body={translate('memory.loadFailBody')}
          primary={{ label: translate('common.retry'), onPress: () => void reload() }}
        />
      ) : !items ? (
        <>
          {intro}
          <SkeletonRows count={3} avatar={false} />
        </>
      ) : (
        <KeyboardAwareScroll contentContainerStyle={styles.list}>
          {intro}
          {!hasAny && <InlineEmpty title={translate('memory.emptyTitle')} description={translate('memory.emptyBody')} />}

          {memoryFields(filled).map((field) => {
            const label = translate(`memory.fields.${field}.label`);
            const item = items[field];
            const draft = drafts[field] ?? item?.value ?? '';
            const dirty = draft.trim() !== (item?.value ?? '');
            return (
              <View key={field} style={styles.card}>
                <View style={styles.cardHead}>
                  <Text style={styles.label}>{label}</Text>
                  {item ? (
                    <Text style={item.written_by_actor ? styles.tagMine : styles.tagCoach}>
                      {item.written_by_actor ? translate('memory.writtenByMe') : translate('memory.tagCoach')}
                    </Text>
                  ) : (
                    <Text style={styles.tagEmpty}>{translate('memory.tagEmpty')}</Text>
                  )}
                </View>
                <Text style={styles.hint}>{translate(`memory.fields.${field}.hint`)}</Text>

                <TextField
                  style={styles.input}
                  value={draft}
                  onChangeText={(t) => setDrafts((d) => ({ ...d, [field]: t }))}
                  placeholder={translate(`memory.fields.${field}.ph`)}
                  accessibilityLabel={label}
                  multiline
                  maxLength={MEMORY_VALUE_MAX}
                />

                {/* 출처 연습이 숨겨졌으면 서버가 null 을 준다 — 값은 그대로고 링크만 없다. */}
                {item?.source_practice_id && !item.written_by_actor && (
                  <Pressable
                    onPress={() =>
                      router.push({
                        pathname: '/report-detail',
                        params: { practiceId: item.source_practice_id as string },
                      })
                    }
                    accessibilityRole="button">
                    <Text style={styles.sourceLink}>{translate('memory.sourceLink')}</Text>
                  </Pressable>
                )}

                <View style={styles.actions}>
                  {!!item && (
                    <Pressable onPress={() => void remove(field)} hitSlop={8}>
                      <Text style={styles.removeText}>{translate('memory.remove')}</Text>
                    </Pressable>
                  )}
                  <View style={styles.spacer} />
                  <Button
                    size="sm"
                    variant="secondary"
                    label={savedField === field ? translate('common.saved') : translate('common.save')}
                    loading={saving === field}
                    loadingLabel={translate('loadingText.saving')}
                    disabled={!dirty || !draft.trim()}
                    onPress={() => save(field, draft)}
                  />
                </View>
              </View>
            );
          })}

          {/* 성별·나이는 프로필로 옮겼다 — 여기서는 어디에 적는지만 알린다. */}
          <View style={styles.profileCard}>
            <Text style={styles.profileText}>{translate('memory.profileNotice')}</Text>
            <Pressable onPress={() => router.push('/profile-edit')} accessibilityRole="button">
              <Text style={styles.profileLink}>{translate('memory.openProfile')}</Text>
            </Pressable>
          </View>

          {hasAny && (
            <Pressable style={styles.removeAll} onPress={() => void remove()}>
              <Text style={styles.removeAllText}>{translate('memory.removeAll')}</Text>
            </Pressable>
          )}
        </KeyboardAwareScroll>
      )}
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  screenHint: { ...type.body2, color: palette.textSub },
  bold: { ...type.body2Bold, color: palette.text },
  list: { padding: space.gutter, paddingTop: space[2], paddingBottom: space[10], gap: space[4] },
  profileCard: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[3], backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4] },
  profileText: { flex: 1, ...type.body2, color: palette.textSub },
  profileLink: { ...type.body2Bold, color: palette.blueDeep },
  card: { borderWidth: 1, borderColor: palette.border, borderRadius: radius.lg, padding: space[4], gap: space[2] },
  cardHead: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[2] },
  label: { ...type.body1Bold, color: palette.text },
  hint: { ...type.caption, color: palette.textMeta },
  tagCoach: { ...type.captionBold, color: palette.blueDeep },
  tagMine: { ...type.captionBold, color: palette.textSub },
  tagEmpty: { ...type.caption, color: palette.textMeta },
  input: { minHeight: 68, paddingVertical: space[3], textAlignVertical: 'top' },
  sourceLink: { ...type.body2Bold, color: palette.blueDeep },
  actions: { flexDirection: 'row', alignItems: 'center' },
  spacer: { flex: 1 },
  removeText: { ...type.body2Bold, color: palette.textSub },
  removeAll: { alignItems: 'center', justifyContent: 'center', height: 48 },
  removeAllText: { ...type.body2Bold, color: palette.danger },
});
