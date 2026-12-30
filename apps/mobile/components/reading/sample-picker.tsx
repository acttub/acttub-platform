import { useRouter } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';

import { useLatestRef } from '@/hooks/use-latest-ref';
import { useLockedTask } from '@/components/reading/use-save';
import { MonologueNameDialog } from '@/components/monologue-name-dialog';
import { useAppDialog } from '@/components/app-dialog';
import { Chip } from '@/components/ui/chip';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { loadExamples, localExamples, type ExampleEntry, type ExampleList } from '@/lib/reading/examples';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import { individualCharacters } from '@/lib/reading/session-plan';
import { loadIntoCurrent, type SavedScript } from '@/lib/reading/store';
import { newRequestId } from '@/lib/request-id';
import { useFirstReading } from '@/hooks/use-first-reading';
import { FIRST_READING_HREF } from '@/lib/reading/first-reading';

// 이름을 받는 곳은 업로드 화면과 예시 화면에서 하나씩이다. 예시 복사는 별도로 확인한 첫 리딩 여부를 쓴다.
export function useSavedScript(screen: 'new' | 'sample') {
  const router = useRouter();
  const firstReading = useFirstReading();
  const firstReadingRef = useLatestRef(firstReading);
  const [naming, setNaming] = useState<{ scriptId: string; characterId: string } | null>(null);

  const openSaved = (saved: SavedScript, sample?: { first: boolean | null }) => {
    const cast = individualCharacters(saved.characters);
    if (cast.length === 1 && cast[0].unnamed) return setNaming({ scriptId: saved.id, characterId: cast[0].id });
    if (sample ? sample.first : firstReadingRef.current) return router.replace(FIRST_READING_HREF);
    if (sample) return router.replace('/reading/detail');
    router.replace({ pathname: '/reading/roles', params: { from: 'new' } });
  };

  const onClose = () => {
    setNaming(null);
    const first = screen === 'new' ? firstReadingRef.current : firstReading;
    router.replace(first ? FIRST_READING_HREF : '/reading/detail');
  };
  return { openSaved, naming, nameDialog: <MonologueNameDialog target={naming} onClose={onClose} /> };
}

type Options = {
  openSaved: ReturnType<typeof useSavedScript>['openSaved'];
  /** 서버 예시를 못 받아 내장 예시를 고른 경우 — 그 글을 채운 대본 넣기로 잇는다. */
  onLocal?: (id: string) => void;
};

/**
 * 예시 대본 고르기(pen R1.15)의 상태와 「이 대본으로 하기」. 예시 대본 화면(reading/sample)과
 * 내 대본 올리기의 「대본 같이 만들기 · 예시 대본 고르기」(10/25, 화면 이동 없이 아래에 펼침)가 같이 쓴다.
 * 서버 예시는 내 대본으로 바로 복사(start)해 대본 상세로 가고, 내장 예시는 그 글이 채워진 대본 넣기로 간다.
 */
export function useSamplePicker({ openSaved, onLocal }: Options) {
  const router = useRouter();
  const firstReadingRef = useLatestRef(useFirstReading());
  const { alert, dialog } = useAppDialog();
  const [list, setList] = useState<ExampleList>(localExamples);
  const [pickedId, setPickedId] = useState(list.examples[0].id);
  const [busy, setBusy] = useState(false);
  const copySample = useLockedTask();
  /** 예시마다 한 요청 id — 실패 뒤 다시 눌러도 같은 id 라 서버에 대본이 둘 생기지 않는다. */
  const requestIds = useRef<Record<string, string>>({});
  const alive = useRef(true);

  useEffect(() => {
    alive.current = true;
    void loadExamples(api.listReadingExamples).then((next) => {
      if (!alive.current) return;
      setList(next);
      setPickedId((id) => (next.examples.some((e) => e.id === id) ? id : next.examples[0].id));
    });
    return () => {
      alive.current = false;
    };
  }, []);

  const entry = list.examples.find((e) => e.id === pickedId) ?? list.examples[0];

  const fail = (message: string) => void alert({ title: t('reading.sampleOpenFailTitle'), message });

  const startFromServer = (id: string) => copySample(
    async () => {
      setBusy(true);
      const requestId = requestIds.current[id] ?? newRequestId();
      requestIds.current[id] = requestId;
      const { script_id } = await api.startReadingExample(id, { request_id: requestId });
      const saved = await loadIntoCurrent(script_id);
      if (!alive.current) return;
      if (!saved) return fail(t('errors.network'));
      openSaved(saved, { first: firstReadingRef.current });
    },
    (error) => {
      if (alive.current) fail(scriptErrorMessage(error));
    },
    () => {
      if (alive.current) setBusy(false);
    },
  );

  const confirm = () => {
    if (list.source === 'server') return void startFromServer(entry.id);
    if (onLocal) return onLocal(entry.id);
    router.push({ pathname: '/reading/new', params: { sample: entry.id } });
  };

  return { list, entry, pick: setPickedId, busy, confirm, dialog };
}

export function SamplePickerBody({
  list,
  entry,
  pick,
  inline = false,
}: {
  list: ExampleList;
  entry: ExampleEntry;
  pick: (id: string) => void;
  inline?: boolean;
}) {
  const lead = entry.preview.find((l) => l.speaker)?.speaker;
  const preview = (
    <View style={[styles.card, inline ? styles.cardInline : styles.cardBordered]} accessibilityLabel={entry.title}>
      <Text style={styles.cardTitle}>{entry.title}</Text>
      <Text style={styles.meta}>
        {entry.summary}
        {entry.dialogueCount > 0 ? ` · ${t('reading.samplePickLines', { count: entry.dialogueCount })}` : ''}
      </Text>
      {entry.preview.map((l, i) => (
        <View key={i} style={styles.row}>
          {l.speaker ? <Text style={[styles.speaker, l.speaker === lead && styles.speakerLead]}>{l.speaker}</Text> : null}
          <Text style={[styles.line, !l.speaker && styles.direction]}>{l.text}</Text>
        </View>
      ))}
    </View>
  );
  const chips = (
    <View style={styles.chips}>
      {list.examples.map((s) => (
        <Chip key={s.id} label={s.title} role="radio" selected={entry.id === s.id} phLabel="reading_sample_chip" onPress={() => pick(s.id)} />
      ))}
    </View>
  );
  return inline ? (
    <>
      {chips}
      {preview}
    </>
  ) : (
    <>
      {preview}
      <Text style={styles.label}>{t('reading.samplePickList')}</Text>
      {chips}
    </>
  );
}

const styles = StyleSheet.create({
  card: { gap: space[2], padding: space[4], borderRadius: radius.lg },
  cardBordered: { backgroundColor: palette.bg, borderWidth: 1, borderColor: palette.border },
  cardInline: { backgroundColor: palette.bgSubtle },
  cardTitle: { ...type.headline, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  row: { flexDirection: 'row', gap: space[3] },
  speaker: { ...type.body2Bold, minWidth: 32, color: palette.text },
  speakerLead: { color: palette.blueDeep },
  line: { ...type.body2, flex: 1, color: palette.text },
  direction: { color: palette.textMeta },
  label: { ...type.body2Bold, color: palette.textSub },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
});
