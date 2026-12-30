import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { runTask } from '@/lib/run-task';
import { ReadingNoScript } from '@/components/reading/no-script';
import { LineEditSheet } from '@/components/line-edit-sheet';
import { TextButton } from '@/components/ui/buttons';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { classifyUnprocessable } from '@/lib/api-request';
import { translate as t } from '@/lib/i18n';
import type { LineDraft } from '@/lib/reading/line-edit';
import { roleLineIndexes } from '@/lib/reading/role-lines';
import { getCurrent, updateScriptMeta, type SavedScript } from '@/lib/reading/store';

/**
 * 배역 수정(SOMA-1203). 목소리 정하기의 배역 줄 [수정]으로 온다. 배역 이름을 이 화면에서 바로 고치고, 이 배역의 대사를
 * 하나씩 눌러 대본 전체(R3.4)와 같은 줄 고치기(LineEditSheet)로 말하는 배역을 바꾼다. 다른 배역으로 옮긴 줄은 목록에서 빠진다.
 */
export default function ReadingRoleEdit() {
  const { id } = useLocalSearchParams<{ id?: string }>();
  const [script, setScript] = useState<SavedScript | null>(getCurrent);
  const [editing, setEditing] = useState<{ index: number; draft: LineDraft } | null>(null);
  /** 이름 입력칸의 값. null 이면 입력칸을 닫아 둔다. */
  const [renaming, setRenaming] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!script) return <ReadingNoScript />;
  const character = script.characters.find((c) => c.id === id);
  const indexes = character ? roleLineIndexes(script.lines, character.name) : [];

  const closeRename = () => {
    setRenaming(null);
    setError(null);
  };

  const saveName = async () => {
    if (!character || renaming === null || saving) return;
    const name = renaming.trim();
    if (name === character.name) return closeRename();
    if (!name) return setError(t('reading.roleEditNameInvalid'));
    setSaving(true);
    setError(null);
    await runTask(
      async () => {
        await updateScriptMeta(script.id, { characters: [{ id: character.id, name }] });
        setScript(getCurrent());
        setRenaming(null);
      },
      (e) => {
        const kind = classifyUnprocessable(e);
        setError(t(kind?.kind === 'reason' && kind.code === 'invalid_characters' ? 'reading.roleEditNameInvalid' : 'reading.lineEditFailed'));
      },
      () => setSaving(false),
    );
  };

  const openEditor = (index: number) => {
    const line = script.lines[index];
    setEditing({ index, draft: { kind: line.type, characterId: character?.id ?? null, text: line.text } });
  };

  return (
    <>
      <ScrollView style={styles.root} contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <View style={styles.head}>
          <Text style={styles.title} numberOfLines={2}>{character?.name ?? ''}</Text>
          <Text style={styles.meta}>{t('reading.voicesLines', { count: indexes.length })}</Text>
        </View>

        {character &&
          (renaming === null ? (
            <Pressable
              style={({ pressed }) => [styles.row, pressed && styles.pressed]}
              onPress={() => setRenaming(character.name)}
              accessibilityRole="button"
              ph-label="reading_role_rename">
              <Text style={styles.rowLabel}>{t('reading.roleEditRename')}</Text>
              <Text style={styles.rowValue} numberOfLines={1}>{character.name}</Text>
            </Pressable>
          ) : (
            <View style={styles.renameBox}>
              <TextField
                charset="loose"
                value={renaming}
                onChangeText={(v) => {
                  setRenaming(v);
                  setError(null);
                }}
                autoFocus
                maxLength={40}
                placeholder={character.name}
                editable={!saving}
                accessibilityLabel={t('reading.roleEditRename')}
              />
              {error && <InlineErrorLine message={error} />}
              <View style={styles.renameActions}>
                {saving ? (
                  <Text style={styles.status}>{t('reading.roleEditSaving')}</Text>
                ) : (
                  <>
                    <TextButton label={t('common.cancel')} onPress={closeRename} />
                    <TextButton label={t('common.save')} onPress={() => void saveName()} />
                  </>
                )}
              </View>
            </View>
          ))}

        <Text style={styles.section}>{t('reading.roleEditLinesSection')}</Text>
        {indexes.length === 0 ? (
          <Text style={styles.meta}>{t('reading.roleEditEmpty')}</Text>
        ) : (
          <View style={styles.list}>
            {indexes.map((i) => (
              <Pressable
                ph-label="reading_role_line"
                key={script.lineIds[i] ?? i}
                style={({ pressed }) => [styles.line, pressed && styles.linePressed]}
                onPress={() => openEditor(i)}
                accessibilityRole="button"
                accessibilityHint={t('reading.lineEditTitle')}>
                <Text style={styles.speaker} numberOfLines={1}>{character?.name}</Text>
                <Text style={styles.text}>{script.lines[i].text}</Text>
              </Pressable>
            ))}
          </View>
        )}
      </ScrollView>
      <LineEditSheet
        scriptId={script.id}
        lineId={editing ? script.lineIds[editing.index] ?? null : null}
        original={editing?.draft ?? null}
        characters={script.characters}
        onClose={(saved) => {
          setEditing(null);
          if (saved) setScript(getCurrent());
        }}
      />
    </>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  content: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[10], gap: space[4] },
  head: { gap: space[1] },
  title: { ...type.title2, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], borderWidth: 1, borderColor: palette.border, borderRadius: radius.lg, padding: space[4] },
  rowLabel: { ...type.body1Bold, color: palette.text },
  rowValue: { ...type.body2, flex: 1, textAlign: 'right', color: palette.textMeta },
  pressed: { opacity: 0.7 },
  renameBox: { gap: space[2], borderWidth: 1, borderColor: palette.border, borderRadius: radius.lg, padding: space[4] },
  renameActions: { flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', minHeight: 40 },
  status: { ...type.body2Bold, color: palette.textMeta, paddingHorizontal: space[4] },
  section: { ...type.headline, color: palette.text, marginTop: space[2] },
  list: { gap: space[1] },
  line: { gap: space[1], borderRadius: 8, paddingHorizontal: space[2], paddingVertical: space[2], marginHorizontal: -space[2] },
  linePressed: { backgroundColor: palette.bgSoft },
  speaker: { ...type.captionBold, color: palette.blueDeep },
  text: { ...type.body2, color: palette.text },
});
