import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';

import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { KeyboardLift } from '@/components/keyboard-lift';
import { useAppDialog } from '@/components/app-dialog';
import { NoteSections } from '@/components/note-sections';
import { SkeletonDetail } from '@/components/ui/skeleton';
import { ReportRating } from '@/components/report-rating';
import { PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { MASCOT } from '@/components/ui/mascot';
import { StatusScreen } from '@/components/ui/status-screen';
import { NoticeBand } from '@/components/ui/notice-band';
import { useLoad } from '@/hooks/use-load';
import { useFocusLoad, useKeptChange } from '@/hooks/use-focus-load';
import { Screen } from '@/components/ui/screen';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { screenApi } from '@/lib/screen-api';
import { formatKoreanDate } from '@/lib/format';
import { translate as t } from '@/lib/i18n';
import { readOptionalJournal } from '@/lib/practice/journal';
import { noteFallbackNotice, noteKindLabel, noteTitle, readOptionalPracticeNote } from '@/lib/practice/note';
import { continueActionFor, continueActionLabel } from '@/lib/practice/resume';
import { setContinueOrigin } from '@/lib/practice/session-state';
import type { PracticeGroupDetail } from '@/lib/practice/types';

/**
 * A12 지난 연습 노트 — 기록에서 회차를 누르면 열린다. 배우 일지가 있는 회차는 일지 화면(app/journal)으로 넘긴다(SOMA-720).
 *
 * 회차 id 로 노트를 읽는다(practice.note). 영상이 파기된 뒤에도 노트는 열린다. 묶음에 열린 테이크가 있으면
 * 「대화 이어 가기」로 그 대화에 돌아가고, 없으면 「다음 테이크 찍기」로 같은 묶음의 다음 회차를 만든다 —
 * 영상은 새로 고르고 장면은 비운 채 시작한다(practice.resume, SOMA-672).
 */
export default function ReportDetailScreen() {
  const router = useRouter();
  const { practiceId } = useLocalSearchParams<{ practiceId?: string }>();
  const { alert, dialog } = useAppDialog();
  const { data, error, reload, setData } = useLoad(practiceId || null, async (id) => {
    const [note, practice, journal] = await Promise.all([
      readOptionalPracticeNote(screenApi.getPracticeNote, id),
      screenApi.getPractice(id).catch(() => null),
      // 일지를 못 읽으면 지금처럼 노트를 보인다. 노트 자체의 조회 실패는 오류로 남긴다.
      readOptionalJournal(screenApi.getPracticeJournal, id).catch(() => null),
    ]);
    return { journal: !!journal, note: journal ? undefined : note, practice: journal ? null : practice };
  });
  // 다시 읽을 때도 노트는 걷고 뼈대를 그리되, 같은 묶음의 조회는 끊지 않는다.
  const refresh = useCallback(() => {
    setData((was) => was && { ...was, note: undefined });
    void reload();
  }, [reload, setData]);
  useKeptChange(refresh);
  useEffect(() => {
    if (practiceId && data?.journal) router.replace({ pathname: '/journal', params: { practiceId } });
  }, [data, practiceId, router]);

  // 아직 받지 못한 값(undefined)과 서버에 노트가 없는 답(null)을 구분한다.
  const note = data?.note;
  const practice = data?.practice;
  const failed = !practiceId || !!error;
  // 열린 테이크가 있는지 보려고 묶음을 읽는다. 못 읽으면 「다음 테이크 찍기」이고, 그때 열린 테이크가 있으면
  // 준비 화면이 409 로 그 대화에 돌려보낸다.
  const [group, setGroup] = useState<Pick<PracticeGroupDetail, 'in_progress_practice_id'> | null>(null);

  // 대화를 마치고 돌아오면 버튼이 바뀌어야 하므로 포커스마다 다시 읽는다.
  const rootId = practice?.root_id;
  useFocusLoad(
    (alive) => {
      if (!rootId) return;
      screenApi
        .getPracticeGroup(rootId)
        .then((loaded) => {
          if (alive()) setGroup(loaded);
        })
        .catch(() => undefined);
    },
    [rootId],
  );

  const action = continueActionFor(group);

  /** 열린 테이크면 그 대화로, 아니면 같은 묶음의 다음 회차로(영상은 새로 고른다). */
  const continuePractice = () => {
    if (action.kind === 'resume') {
      router.push({ pathname: '/coach', params: { practiceId: action.practiceId } });
      return;
    }
    if (!practice) {
      void alert({ title: t(continueActionLabel(action)), message: t('note.loadFail') });
      return;
    }
    setContinueOrigin({ kind: 'group', rootId: practice.root_id, practiceId: practice.id });
    router.push('/upload');
  };

  const fallbackNotice = note ? noteFallbackNotice(note) : null;
  const title = noteTitle(note ?? null, practice?.scene.situation?.trim() || t('history.noSceneTitle'));

  return (
    <Screen header={null} edges={['bottom']}>
      <Stack.Screen options={{ title: t('note.title'), headerShadowVisible: false }} />
      {!failed && !data?.journal && note === undefined && <SkeletonDetail lines={6} />}
      {failed && (
        <StatusScreen
          title={t('note.loadFailTitle')}
          body={t('note.loadFailBody')}
          primary={{ label: t('common.retry'), onPress: refresh }}
        />
      )}
      {!failed && note === null && (
        <StatusScreen kind="empty" mascot={MASCOT.coach} title={t('note.noneTitle')} body={t('note.noneDetailBody')} />
      )}
      {!failed && note && (
        <KeyboardLift aboveSafeBottom>
        <KeyboardAwareScroll contentContainerStyle={styles.body}>
          <View style={styles.heading}>
            <Text style={styles.kind}>{noteKindLabel(note.kind)}</Text>
            <Text style={styles.title}>{title}</Text>
            <Text style={styles.date}>{formatKoreanDate(note.created_at, { month: 'long', day: 'numeric' })}</Text>
            {fallbackNotice && (
              <NoticeBand compact icon="alert-circle" message={fallbackNotice} style={styles.fallback} />
            )}
          </View>

          <NoteSections note={note} />

          {/* 지난 노트에서도 평가를 남기고 고친다 — 초기값은 이미 남긴 평가다(practice.note). */}
          {!!practiceId && <ReportRating practiceId={practiceId} initial={note.my_rating} key={note.id} />}
        </KeyboardAwareScroll>
        <CtaBar safeBottom={false}>
          <PrimaryButton label={t(continueActionLabel(action))} phLabel="report_detail_continue" onPress={continuePractice} />
        </CtaBar>
        </KeyboardLift>
      )}
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[10], gap: space[4] },
  heading: { gap: space[1] },
  kind: { ...type.micro, color: palette.blueDeep },
  title: { ...type.title2, color: palette.text },
  date: { ...type.caption, color: palette.textMeta },
  fallback: { marginTop: space[2] },
});
